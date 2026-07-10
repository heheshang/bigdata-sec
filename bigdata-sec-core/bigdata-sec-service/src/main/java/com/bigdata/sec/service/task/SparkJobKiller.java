package com.bigdata.sec.service.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
public class SparkJobKiller {

    private static final Logger log = LoggerFactory.getLogger(SparkJobKiller.class);

    private final RestTemplate restTemplate;

    @Value("${yarn.resource-manager.url:}")
    private String rmUrl;

    public SparkJobKiller(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    public void killByAppId(String appId) {
        if (appId == null || appId.isBlank()) return;
        log.warn("Killing Spark/YARN application: {}", appId);

        if (rmUrl == null || rmUrl.isBlank()) {
            log.warn("YARN RM URL not configured, cannot kill {}", appId);
            return;
        }

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("Content-Type", "application/json");
            HttpEntity<String> req = new HttpEntity<>("{\"state\": \"KILLED\"}", headers);
            restTemplate.put(rmUrl + "/ws/v1/cluster/apps/" + appId + "/state", req);
            log.info("Successfully killed YARN application: {}", appId);
        } catch (Exception e) {
            log.error("Failed to kill YARN application {}: {}", appId, e.getMessage());
        }
    }
}
