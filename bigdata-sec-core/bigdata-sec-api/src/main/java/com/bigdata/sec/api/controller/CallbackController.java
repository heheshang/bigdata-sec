package com.bigdata.sec.api.controller;

import com.bigdata.sec.service.evidence.AgentBundleService;
import com.bigdata.sec.service.task.TaskConfigService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * REST controller for Airflow DAG completion callbacks.
 *
 * <p>When the Airflow {@code threat_hunt_pipeline} DAG completes all mining tasks,
 * it sends a POST request to this endpoint with the results. This controller:
 * <ol>
 *   <li>Validates the HMAC signature for authenticity</li>
 *   <li>Triggers {@link AgentBundleService} to process generated bundles</li>
 *   <li>Updates task execution status</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/v1/hunt/tasks")
public class CallbackController {

    private static final Logger log = LoggerFactory.getLogger(CallbackController.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final AgentBundleService agentBundleService;
    private final TaskConfigService taskConfigService;

    @Value("${airflow.callback.secret:default-dev-secret-change-in-production}")
    private String callbackSecret;

    public CallbackController(AgentBundleService agentBundleService,
                              TaskConfigService taskConfigService) {
        this.agentBundleService = agentBundleService;
        this.taskConfigService = taskConfigService;
    }

    /**
     * Receive callback from Airflow DAG after mining completes.
     *
     * @param taskId the task identifier (used as bundle subdirectory)
     * @param status the mining status ("mining_done" for successful completion)
     * @param signature the HMAC-SHA256 signature header for validation
     * @param body the request body containing index results
     * @return 200 OK on successful processing
     */
    @PostMapping("/{taskId}/callback")
    public ResponseEntity<Map<String, Object>> handleCallback(
            @PathVariable String taskId,
            @RequestParam String status,
            @RequestHeader("X-Signature") String signature,
            @RequestBody(required = false) Map<String, Object> body) {

        log.info("Received callback for task {} with status '{}'", taskId, status);

        // Validate HMAC signature
        if (!isValidSignature(taskId, status, signature)) {
            log.warn("Invalid HMAC signature for task {} callback", taskId);
            return ResponseEntity.status(401).body(Map.of(
                "error", "Invalid signature",
                "taskId", taskId
            ));
        }

        // Log index results if present
        if (body != null && body.containsKey("index_results")) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> indexResults =
                (List<Map<String, Object>>) body.get("index_results");
            log.info("Index results for task {}: {} indices completed", taskId,
                indexResults != null ? indexResults.size() : 0);
            if (indexResults != null) {
                for (Map<String, Object> result : indexResults) {
                    log.debug("  index: {} status: {} bundles: {}",
                        result.get("index"), result.get("status"), result.get("bundle_count"));
                }
            }
        }

        // Process based on status
        if ("mining_done".equals(status)) {
            try {
                // Find the latest execution for this task (from task_config)
                // Look up execution_id from task_config if body contains it
                Long executionId = extractExecutionId(body);

                // Process bundles asynchronously
                agentBundleService.processBundles(taskId, executionId);
                log.info("Bundle processing triggered for task {}", taskId);

                return ResponseEntity.ok(Map.of(
                    "status", "accepted",
                    "taskId", taskId,
                    "message", "Bundle processing initiated"
                ));
            } catch (Exception e) {
                log.error("Failed to process callback for task {}: {}", taskId, e.getMessage());
                return ResponseEntity.internalServerError().body(Map.of(
                    "error", "Processing failed: " + e.getMessage(),
                    "taskId", taskId
                ));
            }
        } else if ("mining_failed".equals(status)) {
            log.warn("Mining failed for task {}", taskId);
            Long executionId = extractExecutionId(body);
            if (executionId != null && executionId > 0) {
                taskConfigService.updateExecutionStatus(executionId, "FAILED");
            }
            return ResponseEntity.ok(Map.of(
                "status", "acknowledged",
                "taskId", taskId,
                "message", "Mining failure recorded"
            ));
        } else {
            log.warn("Unknown callback status '{}' for task {}", status, taskId);
            return ResponseEntity.badRequest().body(Map.of(
                "error", "Unknown status: " + status,
                "taskId", taskId
            ));
        }
    }

    // ---- Private helpers ----

    /**
     * Validate the HMAC-SHA256 signature.
     *
     * <p>The signature is computed over {@code taskId + status} using the shared secret.
     */
    private boolean isValidSignature(String taskId, String status, String signature) {
        if (signature == null || signature.isBlank()) {
            log.warn("Missing X-Signature header");
            return false;
        }
        try {
            String payload = taskId + status;
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            SecretKeySpec keySpec = new SecretKeySpec(
                callbackSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
            mac.init(keySpec);
            byte[] hmacBytes = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            String expected = Base64.getEncoder().encodeToString(hmacBytes);
            return expected.equals(signature);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            log.error("HMAC computation failed: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Extract the execution ID from the callback body, if present.
     *
     * <p>The body may contain an optional {@code execution_id} field set by the
     * Airflow DAG when triggering the callback.
     */
    private Long extractExecutionId(Map<String, Object> body) {
        if (body == null) return null;
        Object execId = body.get("execution_id");
        if (execId instanceof Number) {
            return ((Number) execId).longValue();
        }
        return null;
    }
}
