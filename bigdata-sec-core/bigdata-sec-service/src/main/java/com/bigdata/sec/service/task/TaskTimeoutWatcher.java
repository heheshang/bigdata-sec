package com.bigdata.sec.service.task;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
public class TaskTimeoutWatcher {

    private static final Logger log = LoggerFactory.getLogger(TaskTimeoutWatcher.class);
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
    private static final Duration RUNNING_TIMEOUT = Duration.ofHours(2);
    private static final Duration AI_PENDING_TIMEOUT = Duration.ofMinutes(30);

    private final JdbcTemplate jdbc;

    public TaskTimeoutWatcher(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @PostConstruct
    public void start() {
        scheduler.scheduleAtFixedRate(this::checkTimeouts, 5, 5, TimeUnit.MINUTES);
        log.info("TaskTimeoutWatcher started — checking every 5 minutes");
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("TaskTimeoutWatcher shut down");
    }

    public void checkTimeouts() {
        Instant runningDeadline = Instant.now().minus(RUNNING_TIMEOUT);
        Instant aiDeadline = Instant.now().minus(AI_PENDING_TIMEOUT);

        int timedOut = jdbc.update(
            "UPDATE task_execution SET status = 'FAILED', error_message = 'Timed out in RUNNING state', " +
            "finished_at = now() WHERE status = 'RUNNING' AND started_at < ?",
            runningDeadline);
        if (timedOut > 0) log.warn("Timed out {} RUNNING tasks", timedOut);

        int aiTimedOut = jdbc.update(
            "UPDATE task_execution SET status = 'FAILED', error_message = 'Timed out in AI_PENDING state', " +
            "finished_at = now() WHERE status = 'AI_PENDING' AND status_changed_at < ?",
            aiDeadline);
        if (aiTimedOut > 0) log.warn("Timed out {} AI_PENDING tasks", aiTimedOut);
    }
}
