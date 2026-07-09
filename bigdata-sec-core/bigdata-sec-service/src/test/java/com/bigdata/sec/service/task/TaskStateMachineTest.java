package com.bigdata.sec.service.task;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TaskStateMachineTest {

    @Test
    void testValidTransitions() {
        assertTrue(TaskState.PENDING.canTransitionTo(TaskState.QUEUED));
        assertTrue(TaskState.PENDING.canTransitionTo(TaskState.CANCELLED));
        assertTrue(TaskState.QUEUED.canTransitionTo(TaskState.RUNNING));
        assertTrue(TaskState.RUNNING.canTransitionTo(TaskState.SUCCESS));
        assertTrue(TaskState.RUNNING.canTransitionTo(TaskState.FAILED));
        assertTrue(TaskState.RUNNING.canTransitionTo(TaskState.CANCELLED));
        assertTrue(TaskState.AI_PENDING.canTransitionTo(TaskState.SUCCESS));
        assertTrue(TaskState.AI_PENDING.canTransitionTo(TaskState.FAILED));
    }

    @Test
    void testInvalidTransitions() {
        assertFalse(TaskState.PENDING.canTransitionTo(TaskState.SUCCESS));
        assertFalse(TaskState.SUCCESS.canTransitionTo(TaskState.RUNNING));
        assertFalse(TaskState.FAILED.canTransitionTo(TaskState.RUNNING));
        assertFalse(TaskState.CANCELLED.canTransitionTo(TaskState.RUNNING));
    }

    @Test
    void testPendingManualReviewTransitions() {
        assertTrue(TaskState.PENDING_MANUAL_REVIEW.canTransitionTo(TaskState.SUCCESS));
        assertTrue(TaskState.PENDING_MANUAL_REVIEW.canTransitionTo(TaskState.FAILED));
        assertFalse(TaskState.PENDING_MANUAL_REVIEW.canTransitionTo(TaskState.RUNNING));
    }
}
