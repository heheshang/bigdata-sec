package com.bigdata.sec.service.task;

import com.bigdata.sec.common.es.delta.DeltaMiningExecutor;
import com.bigdata.sec.common.evidence.EvidenceBundleCompressor;
import com.bigdata.sec.common.evidence.EvidenceFieldFilter;
import com.bigdata.sec.service.agent.PythonAgentClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.file.Paths;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@Service
public class TaskOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(TaskOrchestrator.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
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
        log.info("Starting task execution: {}", taskConfigId);
        try {
            Map<String, Object> config = jdbc.queryForMap(
                "SELECT * FROM task_config WHERE id = ?", taskConfigId);
            String taskType = (String) config.get("task_type");
            String indexName = resolveIndexName(taskType);

            Long executionId = jdbc.queryForObject(
                "INSERT INTO task_execution (task_config_id, status, started_at, created_at) " +
                "VALUES (?, 'RUNNING', now(), now()) RETURNING id", Long.class, taskConfigId);

            jdbc.update("UPDATE task_execution SET status = 'RUNNING', started_at = now(), " +
                "status_changed_at = now() WHERE id = ?", executionId);

            jdbc.update("UPDATE task_execution SET index_type = ? WHERE id = ?",
                taskType, executionId);

            List<Object> hits = miningExecutor.executeDeltaMine(indexName, taskConfigId, executionId);
            log.info("Delta mining returned {} hits for task {}", hits.size(), taskConfigId);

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

            if (requiresReview) {
                jdbc.update("UPDATE task_execution SET status = 'PENDING_MANUAL_REVIEW', " +
                    "status_changed_at = now() WHERE id = ?", executionId);
                log.info("Task {} requires manual review (threatLevel={})", taskConfigId, threatLevel);
            } else {
                jdbc.update("UPDATE task_execution SET status = 'SUCCESS', finished_at = now(), " +
                    "status_changed_at = now() WHERE id = ?", executionId);
                log.info("Task {} completed successfully", taskConfigId);
            }

            return CompletableFuture.completedFuture(taskConfigId);
        } catch (Exception e) {
            log.error("Task execution failed: {}", taskConfigId, e);
            jdbc.update("UPDATE task_execution SET status = 'FAILED', error_message = ?, " +
                "finished_at = now() WHERE task_config_id = ? AND status = 'RUNNING'",
                e.getMessage(), taskConfigId);
            return CompletableFuture.failedFuture(e);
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

    public void cancelTask(Long taskExecutionId, String pipelineId) {
        log.warn("Cancelling task: {} (pipeline: {})", taskExecutionId, pipelineId);
        sparkJobKiller.killByAppId(pipelineId);
        jdbc.update("UPDATE task_execution SET status = 'CANCELLED', finished_at = now() WHERE id = ?",
            taskExecutionId);
    }
}
