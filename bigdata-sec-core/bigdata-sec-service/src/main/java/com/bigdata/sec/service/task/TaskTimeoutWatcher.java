package com.bigdata.sec.service.task;

import com.bigdata.sec.service.repository.jpa.TaskExecutionJpaRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 任务超时监控器，定期扫描超时任务并标记为 FAILED。
 *
 * <p>通过 @Scheduled 风格的线程池每 5 分钟轮询一次：
 * <ul>
 *   <li>RUNNING 超过 2 小时 → FAILED</li>
 *   <li>AI_PENDING 超过 30 分钟 → FAILED</li>
 * </ul>
 */
@Component
public class TaskTimeoutWatcher {

    private static final Logger log = LoggerFactory.getLogger(TaskTimeoutWatcher.class);
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
    /** RUNNING 状态超时阈值：2 小时 */
    private static final Duration RUNNING_TIMEOUT = Duration.ofHours(2);
    /** AI_PENDING 状态超时阈值：30 分钟 */
    private static final Duration AI_PENDING_TIMEOUT = Duration.ofMinutes(30);

    private final TaskExecutionJpaRepository taskExecutionJpaRepository;

    public TaskTimeoutWatcher(TaskExecutionJpaRepository taskExecutionJpaRepository) {
        this.taskExecutionJpaRepository = taskExecutionJpaRepository;
    }

    /** 启动超时检查，延迟 5 分钟后每 5 分钟执行一次 */
    @PostConstruct
    public void start() {
        scheduler.scheduleAtFixedRate(this::checkTimeouts, 5, 5, TimeUnit.MINUTES);
        log.info("TaskTimeoutWatcher started — checking every 5 minutes");
    }

    /** 优雅关闭调度器 */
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

    /** 扫描所有超时任务：RUNNING 超 2h → FAILED，AI_PENDING 超 30min → FAILED */
    public void checkTimeouts() {
        Instant runningDeadline = Instant.now().minus(RUNNING_TIMEOUT);
        Instant aiDeadline = Instant.now().minus(AI_PENDING_TIMEOUT);

        int timedOut = taskExecutionJpaRepository.failRunningExpired(runningDeadline);
        if (timedOut > 0) log.warn("Timed out {} RUNNING tasks", timedOut);

        int aiTimedOut = taskExecutionJpaRepository.failAiPendingExpired(aiDeadline);
        if (aiTimedOut > 0) log.warn("Timed out {} AI_PENDING tasks", aiTimedOut);
    }
}
