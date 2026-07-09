package com.bigdata.sec.service.task;

import java.util.Map;
import java.util.Set;

public enum TaskState {
    PENDING, QUEUED, RUNNING, AI_PENDING, PENDING_MANUAL_REVIEW, SUCCESS, FAILED, CANCELLED;

    private static final Map<TaskState, Set<TaskState>> TRANSITIONS = Map.of(
        PENDING, Set.of(QUEUED, CANCELLED),
        QUEUED, Set.of(RUNNING, CANCELLED),
        RUNNING, Set.of(AI_PENDING, PENDING_MANUAL_REVIEW, SUCCESS, FAILED, CANCELLED),
        AI_PENDING, Set.of(PENDING_MANUAL_REVIEW, SUCCESS, FAILED),
        PENDING_MANUAL_REVIEW, Set.of(SUCCESS, FAILED),
        SUCCESS, Set.of(),
        FAILED, Set.of(),
        CANCELLED, Set.of()
    );

    public boolean canTransitionTo(TaskState target) {
        return TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    public static TaskState fromString(String s) {
        return valueOf(s.toUpperCase());
    }
}
