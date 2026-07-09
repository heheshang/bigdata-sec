package com.bigdata.sec.common.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

@Component
public class TaskMetrics {

    private final Counter taskCreated;
    private final Counter taskSuccess;
    private final Counter taskFailed;
    private final Counter taskTimeout;
    private final Timer taskDuration;
    private final AtomicInteger runningTasks = new AtomicInteger(0);

    public TaskMetrics(MeterRegistry registry) {
        this.taskCreated = registry.counter("sec.task.created");
        this.taskSuccess = registry.counter("sec.task.success");
        this.taskFailed = registry.counter("sec.task.failed");
        this.taskTimeout = registry.counter("sec.task.timeout");
        this.taskDuration = registry.timer("sec.task.duration");
        Gauge.builder("sec.task.running", runningTasks, AtomicInteger::get)
            .strongReference(true)
            .register(registry);
    }

    public void recordCreated() { taskCreated.increment(); }
    public void recordSuccess() { taskSuccess.increment(); }
    public void recordFailed() { taskFailed.increment(); }
    public void recordTimeout() { taskTimeout.increment(); }
    public Timer.Sample startTimer() { return Timer.start(); }
    public void stopTimer(Timer.Sample sample) { sample.stop(taskDuration); }
    public void incrementRunning() { runningTasks.incrementAndGet(); }
    public void decrementRunning() { runningTasks.decrementAndGet(); }
}
