package com.bigdata.sec.service.evidence;

import com.bigdata.sec.service.agent.PythonAgentClient;
import com.bigdata.sec.service.task.TaskConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Orchestrates the processing of agent bundles produced by the Airflow mining pipeline.
 *
 * <p>When the Airflow DAG completes, this service:
 * <ol>
 *   <li>Reads all bundles from HDFS (or local dev filesystem) via {@link HdfsBundleReader}</li>
 *   <li>Merges bundle data into a consolidated input for the Python AI agent</li>
 *   <li>Calls {@link PythonAgentClient} to perform AI threat analysis</li>
 *   <li>Saves the analysis report via {@link TaskConfigService}</li>
 *   <li>Updates the task execution status</li>
 * </ol>
 */
@Service
public class AgentBundleService {

    private static final Logger log = LoggerFactory.getLogger(AgentBundleService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HdfsBundleReader bundleReader;
    private final PythonAgentClient pythonAgent;
    private final TaskConfigService taskConfigService;

    public AgentBundleService(HdfsBundleReader bundleReader,
                              PythonAgentClient pythonAgent,
                              TaskConfigService taskConfigService) {
        this.bundleReader = bundleReader;
        this.pythonAgent = pythonAgent;
        this.taskConfigService = taskConfigService;
    }

    /**
     * Process bundles for a given task: read, merge, analyze, and persist the report.
     *
     * @param taskId       the Airflow task identifier (used as bundle subdirectory name)
     * @param executionId  the task_execution database ID (may be null if not yet created)
     */
    public void processBundles(String taskId, Long executionId) {
        log.info("Processing bundles for task: {} (executionId: {})", taskId, executionId);

        // Step 1: Read all bundles
        List<AgentBundle> bundles = bundleReader.readBundles(taskId);
        if (bundles.isEmpty()) {
            log.warn("No bundles found for task {}, cannot proceed with AI analysis", taskId);
            createFallbackReport(taskId, executionId, "No evidence bundles generated for this task.");
            return;
        }

        log.info("Read {} bundles for task {}", bundles.size(), taskId);

        // Step 2: Prepare merged input for Python AI agent
        Map<String, Object> mergedInput = prepareMergedInput(taskId, bundles);

        // Step 3: Write merged input to temp file for Python agent
        Path tempInputFile;
        try {
            tempInputFile = Files.createTempFile("bundles_" + taskId + "_", ".json");
            Files.writeString(tempInputFile, MAPPER.writeValueAsString(mergedInput),
                StandardOpenOption.TRUNCATE_EXISTING);
            log.debug("Merged bundle input written to: {}", tempInputFile);
        } catch (IOException e) {
            log.error("Failed to write merged bundle input for task {}: {}", taskId, e.getMessage());
            createFallbackReport(taskId, executionId, "Failed to prepare AI input: " + e.getMessage());
            return;
        }

        // Step 4: Call Python AI agent
        int totalEvents = bundles.stream()
            .mapToInt(b -> b.getStatistics() != null ? b.getStatistics().getEventCount() : 0)
            .sum();

        Map<String, Object> analysis;
        try {
            String indexType = resolvePrimaryIndexType(bundles);
            analysis = pythonAgent.analyze(
                executionId != null ? executionId : -1L,
                indexType,
                tempInputFile,
                totalEvents);
            log.info("AI analysis completed for task {}", taskId);
        } catch (Exception e) {
            log.error("Python AI agent call failed for task {}: {}", taskId, e.getMessage());
            createFallbackReport(taskId, executionId, "AI analysis failed: " + e.getMessage());
            return;
        }

        // Step 5: Save report
        try {
            String summary = (String) analysis.getOrDefault("THREAT_SUMMARY", "");
            String threatLevel = extractThreatLevel(analysis);

            if (executionId != null && executionId > 0) {
                taskConfigService.createReport(
                    executionId,
                    "cross_index",
                    "Cross-Index Security Analysis Report — Task " + taskId,
                    summary,
                    threatLevel,
                    "bundles/" + taskId,
                    MAPPER.writeValueAsString(analysis)
                );
                log.info("Report saved for task execution {}", executionId);

                // Update execution status based on analysis
                updateExecutionStatus(executionId, analysis);
            } else {
                log.warn("executionId is null/invalid, skipping report persistence for task {}", taskId);
            }
        } catch (Exception e) {
            log.error("Failed to save report for task {}: {}", taskId, e.getMessage());
        } finally {
            // Clean up temp file
            try {
                Files.deleteIfExists(tempInputFile);
            } catch (IOException e) {
                log.debug("Failed to delete temp file {}: {}", tempInputFile, e.getMessage());
            }
        }
    }

    // ---- Private helpers ----

    /**
     * Merge multiple bundles into a consolidated structured input for the AI agent.
     */
    private Map<String, Object> prepareMergedInput(String taskId, List<AgentBundle> bundles) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("task_id", taskId);
        input.put("index_type", "multi");
        input.put("total_bundles", bundles.size());

        // Collect unique source indices
        Set<String> sourceIndices = bundles.stream()
            .map(AgentBundle::getSourceIndex)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        input.put("source_indices", sourceIndices);

        // Aggregate statistics across all bundles
        int totalEvents = 0;
        Set<String> entities = new LinkedHashSet<>();
        for (AgentBundle bundle : bundles) {
            if (bundle.getStatistics() != null) {
                totalEvents += bundle.getStatistics().getEventCount();
            }
            if (bundle.getEntity() != null && bundle.getEntity().getValue() != null) {
                entities.add(bundle.getEntity().getType() + ":" + bundle.getEntity().getValue());
            }
        }
        input.put("total_events", totalEvents);
        input.put("entities", entities);

        // Collect all timeline events sorted chronologically
        List<Map<String, Object>> allEvents = bundles.stream()
            .filter(b -> b.getTimeline() != null)
            .flatMap(b -> b.getTimeline().stream()
                .map(evt -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ts", evt.getTs());
                    m.put("index", evt.getIndex());
                    m.put("event_type", evt.getEventType());
                    m.put("source_ip", evt.getSourceIp());
                    m.put("destination_ip", evt.getDestinationIp());
                    m.put("action", evt.getAction());
                    m.put("message", evt.getMessage());
                    m.put("bundle_entity", b.getEntity() != null ? b.getEntity().getValue() : null);
                    return m;
                }))
            .sorted(Comparator.comparing(m -> (String) m.getOrDefault("ts", "")))
            .collect(Collectors.toList());

        // Limit events to prevent oversized prompts (keep first 200)
        int maxEvents = Math.min(allEvents.size(), 200);
        input.put("events", allEvents.size() > maxEvents
            ? allEvents.subList(0, maxEvents)
            : allEvents);
        input.put("total_timeline_events", allEvents.size());
        input.put("truncated", allEvents.size() > maxEvents);
        input.put("generated_at", Instant.now().toString());

        return input;
    }

    /**
     * Resolve the primary index type from a list of bundles.
     * Returns "multi" if multiple source indices are present.
     */
    private String resolvePrimaryIndexType(List<AgentBundle> bundles) {
        Set<String> types = bundles.stream()
            .map(AgentBundle::getSourceIndex)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        if (types.isEmpty()) return "unknown";
        if (types.size() == 1) return types.iterator().next();
        return "multi";
    }

    /**
     * Extract threat level from AI analysis result.
     */
    private String extractThreatLevel(Map<String, Object> analysis) {
        String risk = (String) analysis.getOrDefault("RISK_ASSESSMENT", "");
        if (risk.toUpperCase().contains("CRITICAL")) return "CRITICAL";
        if (risk.toUpperCase().contains("HIGH")) return "HIGH";
        if (risk.toUpperCase().contains("MEDIUM")) return "MEDIUM";
        return "LOW";
    }

    /**
     * Update task execution status based on analysis result.
     */
    private void updateExecutionStatus(Long executionId, Map<String, Object> analysis) {
        try {
            boolean fallback = Boolean.TRUE.equals(analysis.get("fallback"));
            boolean requiresReview = Boolean.TRUE.equals(analysis.get("requires_manual_review"));
            String risk = extractThreatLevel(analysis);
            boolean isCritical = "CRITICAL".equals(risk);

            String newStatus;
            if (fallback || requiresReview || isCritical) {
                newStatus = "PENDING_MANUAL_REVIEW";
            } else {
                newStatus = "SUCCESS";
            }

            // Use a simple UPDATE via TaskConfigService's JdbcTemplate
            // We rely on the fact that TaskConfigService has package-private access to jdbc
            // or we can just call update directly
            taskConfigService.updateExecutionStatus(executionId, newStatus);
            log.info("Updated execution {} status to {}", executionId, newStatus);
        } catch (Exception e) {
            log.error("Failed to update execution status for {}: {}", executionId, e.getMessage());
        }
    }

    /**
     * Create a fallback report when AI analysis cannot be completed.
     */
    private void createFallbackReport(String taskId, Long executionId, String reason) {
        if (executionId == null || executionId <= 0) {
            log.warn("Invalid executionId, cannot create fallback report for task {}", taskId);
            return;
        }
        try {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("THREAT_SUMMARY", "Analysis skipped: " + reason);
            fallback.put("ATTACK_CHAIN", "");
            fallback.put("RISK_ASSESSMENT", "LOW: Analysis unavailable.");
            fallback.put("AFFECTED_ASSETS", "Unknown (analysis unavailable).");
            fallback.put("RECOMMENDATIONS", "Review raw evidence bundles manually. Bundle path: bundles/" + taskId);
            fallback.put("fallback", true);
            fallback.put("requires_manual_review", true);

            taskConfigService.createReport(
                executionId,
                "cross_index_fallback",
                "Cross-Index Security Analysis Report (Fallback) — Task " + taskId,
                "Analysis skipped: " + reason,
                "LOW",
                "bundles/" + taskId,
                MAPPER.writeValueAsString(fallback)
            );

            taskConfigService.updateExecutionStatus(executionId, "PENDING_MANUAL_REVIEW");
            log.info("Fallback report created for task execution {}", executionId);
        } catch (Exception e) {
            log.error("Failed to create fallback report for task {}: {}", taskId, e.getMessage());
        }
    }
}
