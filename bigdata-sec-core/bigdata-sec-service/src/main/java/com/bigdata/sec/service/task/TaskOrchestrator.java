package com.bigdata.sec.service.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;

@Service
public class TaskOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(TaskOrchestrator.class);
    private final JdbcTemplate jdbc;
    private final SparkJobKiller sparkJobKiller;

    public TaskOrchestrator(JdbcTemplate jdbc, SparkJobKiller sparkJobKiller) {
        this.jdbc = jdbc;
        this.sparkJobKiller = sparkJobKiller;
    }

    @Async("taskExecutor")
    public CompletableFuture<Long> executeTask(Long taskConfigId) {
        log.info("Starting task execution: {}", taskConfigId);
        try {
            return CompletableFuture.completedFuture(taskConfigId);
        } catch (Exception e) {
            log.error("Task execution failed: {}", taskConfigId, e);
            return CompletableFuture.failedFuture(e);
        }
    }

    public void cancelTask(Long taskExecutionId, String pipelineId) {
        log.warn("Cancelling task: {} (pipeline: {})", taskExecutionId, pipelineId);
        sparkJobKiller.killByAppId(pipelineId);
        jdbc.update("UPDATE task_execution SET status = 'CANCELLED', finished_at = now() WHERE id = ?",
            taskExecutionId);
    }
}
