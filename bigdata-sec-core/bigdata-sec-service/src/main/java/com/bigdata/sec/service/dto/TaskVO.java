package com.bigdata.sec.service.dto;

import java.time.Instant;

public class TaskVO {
    private Long id;
    private String taskName;
    private String taskType;
    private String status;
    private Instant createdAt;

    public TaskVO() {}
    public TaskVO(Long id, String taskName, String taskType, String status, Instant createdAt) {
        this.id = id; this.taskName = taskName; this.taskType = taskType;
        this.status = status; this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTaskName() { return taskName; }
    public void setTaskName(String taskName) { this.taskName = taskName; }
    public String getTaskType() { return taskType; }
    public void setTaskType(String taskType) { this.taskType = taskType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}