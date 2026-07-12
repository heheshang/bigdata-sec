package com.bigdata.sec.service.task;

import java.util.Map;
import java.util.Set;

/**
 * 任务状态枚举，定义 9 种状态及其合法跃迁。
 *
 * <p>状态流程：PENDING → QUEUED → RUNNING → AI_PENDING → PENDING_MANUAL_REVIEW → SUCCESS/FAILED
 * <br>高风险触发下钻：AI_PENDING → DRILL_DOWN → AI_PENDING
 * <br>任何阶段可取消：PENDING/QUEUED/RUNNING → CANCELLED
 */
public enum TaskState {
    PENDING, QUEUED, RUNNING, DRILL_DOWN, AI_PENDING, PENDING_MANUAL_REVIEW, SUCCESS, FAILED, CANCELLED;

    private static final Map<TaskState, Set<TaskState>> TRANSITIONS = Map.of(
        PENDING, Set.of(QUEUED, CANCELLED),
        QUEUED, Set.of(RUNNING, CANCELLED),
        RUNNING, Set.of(DRILL_DOWN, AI_PENDING, PENDING_MANUAL_REVIEW, SUCCESS, FAILED, CANCELLED),
        DRILL_DOWN, Set.of(SUCCESS, FAILED),
        AI_PENDING, Set.of(PENDING_MANUAL_REVIEW, SUCCESS, FAILED),
        PENDING_MANUAL_REVIEW, Set.of(SUCCESS, FAILED),
        SUCCESS, Set.of(),
        FAILED, Set.of(),
        CANCELLED, Set.of()
    );

    /** 判断当前状态能否跃迁到目标状态（基于 TRANSITIONS 映射表） */
    public boolean canTransitionTo(TaskState target) {
        return TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

}
