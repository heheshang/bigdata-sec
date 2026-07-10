package com.bigdata.sec.service.pipeline;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * REST client for the Airflow API.
 *
 * <p>Enables triggering DAG runs and polling their status from the Java service.
 * Supports basic authentication and configurable base URL via Spring configuration.
 */
@Component
public class AirflowClient {

    private static final Logger log = LoggerFactory.getLogger(AirflowClient.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RestTemplate restTemplate;

    @Value("${airflow.base-url:http://localhost:8081}")
    private String baseUrl;

    @Value("${airflow.username:airflow}")
    private String username;

    @Value("${airflow.password:airflow}")
    private String password;

    public AirflowClient(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    /**
     * Trigger a DAG run with the given configuration.
     *
     * @param dagId the Airflow DAG ID
     * @param conf  configuration map passed to the DAG run
     * @return the DAG run ID
     */
    public String triggerDag(String dagId, Map<String, Object> conf) {
        String url = baseUrl + "/api/v1/dags/" + dagId + "/dagRuns";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("conf", conf);

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, buildHeaders());
        log.info("Triggering Airflow DAG: {} at {}", dagId, url);

        try {
            ResponseEntity<DagRunResponse> response = restTemplate.exchange(
                url, HttpMethod.POST, request, DagRunResponse.class);
            DagRunResponse dagRun = response.getBody();
            String dagRunId = dagRun != null ? dagRun.getDagRunId() : null;
            log.info("Airflow DAG {} triggered, dag_run_id: {}", dagId, dagRunId);
            return dagRunId;
        } catch (Exception e) {
            log.error("Failed to trigger Airflow DAG {}: {}", dagId, e.getMessage());
            throw new RuntimeException("Failed to trigger Airflow DAG: " + dagId, e);
        }
    }

    /**
     * Poll the status of a DAG run.
     *
     * @param dagId    the Airflow DAG ID
     * @param dagRunId the DAG run ID returned by triggerDag
     * @return the current DagRunState
     */
    public DagRunState getDagRunStatus(String dagId, String dagRunId) {
        String url = baseUrl + "/api/v1/dags/" + dagId + "/dagRuns/" + dagRunId;

        HttpEntity<Void> request = new HttpEntity<>(buildHeaders());
        log.debug("Polling Airflow DAG run status: {} / {}", dagId, dagRunId);

        try {
            ResponseEntity<DagRunResponse> response = restTemplate.exchange(
                url, HttpMethod.GET, request, DagRunResponse.class);
            DagRunResponse dagRun = response.getBody();
            if (dagRun == null) {
                log.warn("Empty response when polling DAG run {} / {}", dagId, dagRunId);
                return DagRunState.FAILED;
            }
            DagRunState state = dagRun.getDagRunState();
            log.debug("Airflow DAG {} / {} state: {}", dagId, dagRunId, state);
            return state;
        } catch (Exception e) {
            log.error("Failed to poll Airflow DAG run {} / {}: {}", dagId, dagRunId, e.getMessage());
            return DagRunState.FAILED;
        }
    }

    /**
     * List all task instances for a DAG run, including their states.
     *
     * @param dagId    the Airflow DAG ID
     * @param dagRunId the DAG run ID
     * @return list of task instance maps with state, task_id, etc.
     */
    public List<Map<String, Object>> getTaskInstances(String dagId, String dagRunId) {
        String url = baseUrl + "/api/v1/dags/" + dagId + "/dagRuns/" + dagRunId + "/taskInstances";

        HttpEntity<Void> request = new HttpEntity<>(buildHeaders());
        log.debug("Fetching task instances for DAG run {} / {}", dagId, dagRunId);

        try {
            ResponseEntity<String> response = restTemplate.exchange(
                url, HttpMethod.GET, request, String.class);
            Map<String, Object> body = MAPPER.readValue(
                response.getBody(), new TypeReference<>() {});
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> taskInstances =
                (List<Map<String, Object>>) body.getOrDefault("task_instances", List.of());
            return taskInstances;
        } catch (Exception e) {
            log.error("Failed to fetch task instances for {} / {}: {}",
                dagId, dagRunId, e.getMessage());
            return List.of();
        }
    }

    // ---- Private helpers ----

    private HttpHeaders buildHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (username != null && !username.isBlank()) {
            String auth = username + ":" + (password != null ? password : "");
            byte[] encoded = Base64.getEncoder().encode(auth.getBytes(StandardCharsets.UTF_8));
            headers.set("Authorization", "Basic " + new String(encoded, StandardCharsets.UTF_8));
        }
        return headers;
    }
}
