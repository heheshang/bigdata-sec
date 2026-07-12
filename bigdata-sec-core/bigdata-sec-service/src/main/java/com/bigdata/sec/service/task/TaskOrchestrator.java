package com.bigdata.sec.service.task;

import com.bigdata.sec.common.es.delta.DeltaMiningExecutor;
import com.bigdata.sec.common.evidence.EvidenceBundleCompressor;
import com.bigdata.sec.common.evidence.EvidenceFieldFilter;
import com.bigdata.sec.service.agent.PythonAgentClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.file.Paths;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;



@Service
public class TaskOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(TaskOrchestrator.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_DRILL_DOWN_DEPTH = 1;
    private final JdbcTemplate jdbc;
    private final SparkJobKiller sparkJobKiller;
    private final DeltaMiningExecutor miningExecutor;
    private final EvidenceFieldFilter evidenceFilter;
    private final PythonAgentClient pythonAgent;
    private final TaskConfigService taskConfigService;

    @Value("${task.evidence.output-dir:/tmp/sec/evidence}")
    private String evidenceOutputDir;

    public TaskOrchestrator(JdbcTemplate jdbc, SparkJobKiller sparkJobKiller,
                            DeltaMiningExecutor miningExecutor,
                            EvidenceFieldFilter evidenceFilter,
                            PythonAgentClient pythonAgent,
                            TaskConfigService taskConfigService) {
        this.jdbc = jdbc;
        this.sparkJobKiller = sparkJobKiller;
        this.miningExecutor = miningExecutor;
        this.evidenceFilter = evidenceFilter;
        this.pythonAgent = pythonAgent;
        this.taskConfigService = taskConfigService;
    }

    @Async("taskExecutor")
    public CompletableFuture<Long> executeTask(Long taskConfigId) {
        MDC.put("taskId", String.valueOf(taskConfigId));
        long startTime = System.currentTimeMillis();
        log.info("Starting task execution: {}", taskConfigId);
        try {
            Map<String, Object> config = jdbc.queryForMap(
                "SELECT * FROM task_config WHERE id = ?", taskConfigId);
            String taskType = (String) config.get("task_type");
            String indexName = resolveIndexName(taskType);

            Long executionId = jdbc.queryForObject(
                "INSERT INTO task_execution (task_config_id, status, started_at, created_at) " +
                "VALUES (?, 'RUNNING', now(), now()) RETURNING id", Long.class, taskConfigId);
            MDC.put("executionId", String.valueOf(executionId));

            jdbc.update("UPDATE task_execution SET status = 'RUNNING', started_at = now(), " +
                "status_changed_at = now() WHERE id = ?", executionId);

            jdbc.update("UPDATE task_execution SET index_type = ? WHERE id = ?",
                taskType, executionId);

            List<Object> hits = miningExecutor.executeDeltaMine(indexName, taskConfigId, executionId);
            log.info("Delta mining returned {} hits for task {} (type={})", hits.size(), taskConfigId, taskType);

            EvidenceBundleCompressor compressor = new EvidenceBundleCompressor(evidenceFilter);
            String evidencePath = compressor.compressToJsonLines(
                (List<Map<String, Object>>) (List) hits,
                Paths.get(evidenceOutputDir),
                String.valueOf(taskConfigId),
                taskType);
            log.info("Evidence written to: {}", evidencePath);

            jdbc.update("UPDATE task_execution SET status = 'AI_PENDING', status_changed_at = now(), " +
                "es_delta_cursor = ? WHERE id = ?",
                Timestamp.from(Instant.now()), executionId);

            Map<String, Object> analysis = pythonAgent.analyze(
                taskConfigId, taskType, Paths.get(evidencePath), hits.size());
            log.info("AI analysis completed for task {}", taskConfigId);

            boolean requiresReview = isRequiresReview(analysis);
            String threatLevel = extractThreatLevel(analysis);

            taskConfigService.createReport(
                executionId,
                "standard",
                "Security Analysis Report — " + config.get("task_name"),
                (String) analysis.getOrDefault("THREAT_SUMMARY", ""),
                threatLevel,
                evidencePath,
                MAPPER.writeValueAsString(analysis)
            );

            triggerDrillDown(taskConfigId, executionId, analysis, taskType, threatLevel, config);

            if (requiresReview) {
                jdbc.update("UPDATE task_execution SET status = 'PENDING_MANUAL_REVIEW', " +
                    "status_changed_at = now() WHERE id = ?", executionId);
                log.info("Task {} requires manual review (threatLevel={})", taskConfigId, threatLevel);
            } else {
                jdbc.update("UPDATE task_execution SET status = 'SUCCESS', finished_at = now(), " +
                    "status_changed_at = now() WHERE id = ?", executionId);
                log.info("Task {} completed successfully", taskConfigId);
            }

            long elapsed = System.currentTimeMillis() - startTime;
            log.info("Task {} completed in {}ms", taskConfigId, elapsed);
            return CompletableFuture.completedFuture(taskConfigId);
        } catch (Exception e) {
            log.error("Task execution failed: {}", taskConfigId, e);
            jdbc.update("UPDATE task_execution SET status = 'FAILED', error_message = ?, " +
                "finished_at = now() WHERE task_config_id = ? AND status = 'RUNNING'",
                e.getMessage(), taskConfigId);
            return CompletableFuture.failedFuture(e);
        } finally {
            MDC.clear();
        }
    }

    private boolean isRequiresReview(Map<String, Object> analysis) {
        if (Boolean.TRUE.equals(analysis.get("fallback"))) return false;
        if (Boolean.TRUE.equals(analysis.get("requires_manual_review"))) return true;
        String risk = (String) analysis.getOrDefault("RISK_ASSESSMENT", "");
        return risk.toUpperCase().contains("CRITICAL");
    }

    private String extractThreatLevel(Map<String, Object> analysis) {
        String risk = (String) analysis.getOrDefault("RISK_ASSESSMENT", "");
        if (risk.toUpperCase().contains("CRITICAL")) return "CRITICAL";
        if (risk.toUpperCase().contains("HIGH")) return "HIGH";
        if (risk.toUpperCase().contains("MEDIUM")) return "MEDIUM";
        return "LOW";
    }

    private String resolveIndexName(String taskType) {
        return switch (taskType) {
            case "host" -> "sec-host-*";
            case "network" -> "sec-network-*";
            case "app" -> "sec-app-*";
            case "audit" -> "sec-audit-*";
            case "auth" -> "sec-auth-*";
            default -> throw new IllegalArgumentException("Unknown task type: " + taskType);
        };
    }

    private void triggerDrillDown(Long taskConfigId, Long parentExecutionId,
                                    Map<String, Object> analysis, String taskType,
                                    String threatLevel, Map<String, Object> config) {
        MDC.put("taskId", "drill-" + taskConfigId);
        MDC.put("executionId", String.valueOf(parentExecutionId));
        try {
            List<DeltaMiningExecutor.EntityFilter> entities = extractEntitiesFromAnalysis(analysis);
            if (entities.isEmpty()) {
                log.debug("No high-risk entities found, skipping drill-down for task {}", taskConfigId);
                return;
            }
            if (!"HIGH".equals(threatLevel) && !"CRITICAL".equals(threatLevel)) {
                log.debug("Threat level {} below HIGH threshold, skipping drill-down for task {}",
                    threatLevel, taskConfigId);
                return;
            }

            int miningDepth = 0;
            if (miningDepth >= MAX_DRILL_DOWN_DEPTH) return;

            Long childExecutionId = taskConfigService.createChildExecution(
                parentExecutionId, taskConfigId, miningDepth + 1);
            log.info("Created drill-down execution {} (depth={}) for parent {}", childExecutionId, miningDepth + 1, parentExecutionId);

            String[] expanded = computeExpandedWindow(config);
            List<Map<String, Object>> drillEvents = miningExecutor.executeEntityMine(
                childExecutionId, entities, expanded[0], expanded[1]);
            if (drillEvents.isEmpty()) {
                log.info("No drill-down events found for execution {}, marking SUCCESS", childExecutionId);
                jdbc.update("UPDATE task_execution SET status = 'SUCCESS', finished_at = now() WHERE id = ?",
                    childExecutionId);
                return;
            }

            Map<String, Object> drillReport = runDrillPipeline(childExecutionId, drillEvents, taskType);
            taskConfigService.appendDrillDownReport(parentExecutionId, drillReport);

            jdbc.update("UPDATE task_execution SET status = 'SUCCESS', finished_at = now() WHERE id = ?",
                childExecutionId);
            log.info("Drill-down completed for parent execution {}, child {}", parentExecutionId, childExecutionId);
        } catch (Exception e) {
            log.error("Drill-down failed for execution {}: {}", parentExecutionId, e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private List<DeltaMiningExecutor.EntityFilter> extractEntitiesFromAnalysis(Map<String, Object> analysis) {
        List<Map<String, Object>> rawEntities = (List<Map<String, Object>>) analysis.get("high_risk_entities");
        if (rawEntities == null || rawEntities.isEmpty()) return List.of();

        return rawEntities.stream()
            .map(e -> new DeltaMiningExecutor.EntityFilter(
                (String) e.get("type"),
                (String) e.get("value"),
                ((Number) e.getOrDefault("event_count", 0)).intValue(),
                (List<String>) e.get("indices_seen")
            ))
            .collect(Collectors.toList());
    }

    @SuppressWarnings("unchecked")
    private String[] computeExpandedWindow(Map<String, Object> config) {
        try {
            Object paramsObj = config.get("params");
            if (paramsObj == null) {
                log.warn("No params in task_config, drill-down without time filter");
                return new String[]{null, null};
            }

            Map<String, Object> params;
            if (paramsObj instanceof Map) {
                params = (Map<String, Object>) paramsObj;
            } else if (paramsObj instanceof String) {
                params = MAPPER.readValue((String) paramsObj, Map.class);
            } else {
                params = MAPPER.readValue(paramsObj.toString(), Map.class);
            }

            String windowStart = (String) params.get("window_start");
            String windowEnd = (String) params.get("window_end");

            if (windowStart == null || windowEnd == null) {
                log.warn("Missing window_start/window_end in params, drill-down without time filter");
                return new String[]{null, null};
            }

            Instant start = Instant.parse(windowStart).minus(7, ChronoUnit.DAYS);
            Instant end = Instant.parse(windowEnd).plus(1, ChronoUnit.DAYS);

            log.info("Expanded drill-down window: {} to {} (original: {} to {})",
                start, end, windowStart, windowEnd);
            return new String[]{start.toString(), end.toString()};
        } catch (Exception e) {
            log.error("Failed to compute expanded window, drill-down without time filter: {}", e.getMessage());
            return new String[]{null, null};
        }
    }

    private Map<String, Object> runDrillPipeline(Long execId, List<Map<String, Object>> events, String taskType) {
        try {
            EvidenceBundleCompressor compressor = new EvidenceBundleCompressor(evidenceFilter);
            String evidencePath = compressor.compressToJsonLines(
                events, Paths.get(evidenceOutputDir), String.valueOf(execId), taskType + "_drill");

            Map<String, Object> analysis = pythonAgent.analyze(
                execId, taskType, Paths.get(evidencePath), events.size());

            Map<String, Object> report = new LinkedHashMap<>();
            report.put("title", "Drill-down Analysis — Entity Deep Dive");
            report.put("generated_at", Instant.now().toString());
            report.put("summary", analysis.getOrDefault("THREAT_SUMMARY", ""));
            report.put("attack_chain", analysis.getOrDefault("ATTACK_CHAIN", ""));
            report.put("risk_assessment", analysis.getOrDefault("RISK_ASSESSMENT", ""));
            report.put("affected_assets", analysis.getOrDefault("AFFECTED_ASSETS", ""));
            report.put("recommendations", analysis.getOrDefault("RECOMMENDATIONS", ""));
            report.put("evidence_count", events.size());
            report.put("llm_fallback", analysis.getOrDefault("fallback", false));
            report.put("requires_manual_review", analysis.getOrDefault("requires_manual_review", false));
            return report;
        } catch (Exception e) {
            log.error("Drill-down pipeline failed for execution {}", execId, e);
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("title", "Drill-down Analysis (failed)");
            fallback.put("summary", "Analysis pipeline failed: " + e.getMessage());
            fallback.put("risk_assessment", "UNKNOWN");
            fallback.put("evidence_count", events.size());
            return fallback;
        }
    }

    public void cancelTask(Long taskExecutionId, String pipelineId) {
        MDC.put("taskId", "cancel-" + taskExecutionId);
        log.warn("Cancelling task: {} (pipeline: {})", taskExecutionId, pipelineId);
        sparkJobKiller.killByAppId(pipelineId);
        jdbc.update("UPDATE task_execution SET status = 'CANCELLED', finished_at = now() WHERE id = ?",
            taskExecutionId);
        MDC.clear();
    }
}
