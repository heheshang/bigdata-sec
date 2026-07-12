package com.bigdata.sec.service.task;

import com.bigdata.sec.common.es.delta.DeltaMiningExecutor;
import com.bigdata.sec.common.evidence.EvidenceBundleCompressor;
import com.bigdata.sec.common.evidence.EvidenceFieldFilter;
import com.bigdata.sec.service.agent.PythonAgentClient;
import com.bigdata.sec.service.entity.TaskConfigEntity;
import com.bigdata.sec.service.entity.TaskExecutionEntity;
import com.bigdata.sec.service.repository.jpa.TaskConfigJpaRepository;
import com.bigdata.sec.service.repository.jpa.TaskExecutionJpaRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.file.Paths;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * 任务编排核心 Service，驱动任务从创建到完成的完整生命周期。
 *
 * <p>状态流转：PENDING → QUEUED → RUNNING → (AI_PENDING ↔ DRILL_DOWN) → PENDING_MANUAL_REVIEW → SUCCESS/FAILED
 * <br>下钻逻辑：AI 分析返回 HIGH 风险实体 → 触发增量挖掘（DeltaMiningExecutor）→ DRILL_DOWN → 重新 AI 分析
 * <br>异步执行：所有 RUNNING/AI_PENDING 状态使用 @Async + CompletableFuture
 */
@Service
public class TaskOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(TaskOrchestrator.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** 最大下钻深度，防止递归循环 */
    private static final int MAX_DRILL_DOWN_DEPTH = 1;
    private final TaskConfigJpaRepository taskConfigJpaRepository;
    private final TaskExecutionJpaRepository taskExecutionJpaRepository;
    private final SparkJobKiller sparkJobKiller;
    private final DeltaMiningExecutor miningExecutor;
    private final EvidenceFieldFilter evidenceFilter;
    private final PythonAgentClient pythonAgent;
    private final TaskConfigService taskConfigService;

    @Value("${task.evidence.output-dir:/tmp/sec/evidence}")
    private String evidenceOutputDir;

    public TaskOrchestrator(TaskConfigJpaRepository taskConfigJpaRepository,
                            TaskExecutionJpaRepository taskExecutionJpaRepository,
                            SparkJobKiller sparkJobKiller,
                            DeltaMiningExecutor miningExecutor,
                            EvidenceFieldFilter evidenceFilter,
                            PythonAgentClient pythonAgent,
                            TaskConfigService taskConfigService) {
        this.taskConfigJpaRepository = taskConfigJpaRepository;
        this.taskExecutionJpaRepository = taskExecutionJpaRepository;
        this.sparkJobKiller = sparkJobKiller;
        this.miningExecutor = miningExecutor;
        this.evidenceFilter = evidenceFilter;
        this.pythonAgent = pythonAgent;
        this.taskConfigService = taskConfigService;
    }

    /**
     * 执行任务主流程：增量挖掘 → 证据打包 → AI 分析 → 下钻判断 → 状态标记。
     *
     * <p>每个步骤会更新 TaskExecution 的状态，失败时捕获异常并标记 FAILED。
     */
    @Async("taskExecutor")
    public CompletableFuture<Long> executeTask(Long taskConfigId) {
        MDC.put("taskId", String.valueOf(taskConfigId));
        long startTime = System.currentTimeMillis();
        log.info("Starting task execution: {}", taskConfigId);
        try {
            TaskConfigEntity config = taskConfigJpaRepository.findById(taskConfigId)
                .orElseThrow(() -> new RuntimeException("Task config not found: " + taskConfigId));
            String taskType = config.getTaskType();
            String indexName = resolveIndexName(taskType);

            TaskExecutionEntity exec = new TaskExecutionEntity();
            exec.setTaskConfigId(taskConfigId);
            exec.setStatus(TaskState.RUNNING);
            exec.setStartedAt(Instant.now());
            TaskExecutionEntity savedExec = taskExecutionJpaRepository.save(exec);
            Long executionId = savedExec.getId();
            MDC.put("executionId", String.valueOf(executionId));

            taskExecutionJpaRepository.updatePipelineId(executionId, "local-" + executionId);
            taskExecutionJpaRepository.updateIndexType(executionId, taskType);

            List<Object> hits = miningExecutor.executeDeltaMine(indexName, taskConfigId, executionId);
            log.info("Delta mining returned {} hits for task {} (type={})", hits.size(), taskConfigId, taskType);

            EvidenceBundleCompressor compressor = new EvidenceBundleCompressor(evidenceFilter);
            String evidencePath = compressor.compressToJsonLines(
                (List<Map<String, Object>>) (List) hits,
                Paths.get(evidenceOutputDir),
                String.valueOf(taskConfigId),
                taskType);
            log.info("Evidence written to: {}", evidencePath);

            taskExecutionJpaRepository.updateStatus("AI_PENDING", executionId);
            taskExecutionJpaRepository.updateDeltaCursor(executionId, Instant.now());

            Map<String, Object> analysis = pythonAgent.analyze(
                taskConfigId, taskType, Paths.get(evidencePath), hits.size());
            log.info("AI analysis completed for task {}", taskConfigId);

            boolean requiresReview = isRequiresReview(analysis);
            String threatLevel = extractThreatLevel(analysis);

            taskConfigService.createReport(
                executionId,
                "standard",
                "Security Analysis Report — " + config.getTaskName(),
                (String) analysis.getOrDefault("THREAT_SUMMARY", ""),
                threatLevel,
                evidencePath,
                MAPPER.writeValueAsString(analysis)
            );

            triggerDrillDown(taskConfigId, executionId, analysis, taskType, threatLevel, config);

            if (requiresReview) {
                taskExecutionJpaRepository.updateStatus("PENDING_MANUAL_REVIEW", executionId);
                log.info("Task {} requires manual review (threatLevel={})", taskConfigId, threatLevel);
            } else {
                taskExecutionJpaRepository.updateStatus("SUCCESS", executionId);
                log.info("Task {} completed successfully", taskConfigId);
            }

            long elapsed = System.currentTimeMillis() - startTime;
            log.info("Task {} completed in {}ms", taskConfigId, elapsed);
            return CompletableFuture.completedFuture(taskConfigId);
        } catch (Exception e) {
            log.error("Task execution failed: {}", taskConfigId, e);
            taskExecutionJpaRepository.updateStatusByConfigIdAndStatus("FAILED",
                e.getMessage() != null ? e.getMessage().substring(0, Math.min(e.getMessage().length(), 1000)) : "Unknown error",
                taskConfigId, "RUNNING");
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
        return "sec-" + taskType + "-*";
    }

    /**
     * 下钻分析：当 AI 报告 HIGH / CRITICAL 风险实体时，创建子任务进行增量实体挖掘。
     *
     * <p>时间窗口自动扩展（前 7 天 + 后 1 天），结果追加到父执行记录的 drill_down 字段（jsonb_set）。
     */
    private void triggerDrillDown(Long taskConfigId, Long parentExecutionId,
                                    Map<String, Object> analysis, String taskType,
                                    String threatLevel, TaskConfigEntity config) {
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
                taskExecutionJpaRepository.updateStatus("SUCCESS", childExecutionId);
                return;
            }

            Map<String, Object> drillReport = runDrillPipeline(childExecutionId, drillEvents, taskType);
            taskConfigService.appendDrillDownReport(parentExecutionId, drillReport);

            taskExecutionJpaRepository.updateStatus("SUCCESS", childExecutionId);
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
    private String[] computeExpandedWindow(TaskConfigEntity config) {
        try {
            String paramsStr = config.getParams();
            if (paramsStr == null) {
                log.warn("No params in task_config, drill-down without time filter");
                return new String[]{null, null};
            }

            Map<String, Object> params = MAPPER.readValue(paramsStr, Map.class);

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

    /** 取消任务：kill Spark 作业 + 更新状态为 CANCELLED */
    public void cancelTask(Long taskExecutionId, String pipelineId) {
        MDC.put("taskId", "cancel-" + taskExecutionId);
        log.warn("Cancelling task: {} (pipeline: {})", taskExecutionId, pipelineId);
        sparkJobKiller.killByAppId(pipelineId);
        taskExecutionJpaRepository.updateStatus("CANCELLED", taskExecutionId);
        MDC.clear();
    }
}
