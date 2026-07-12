package com.bigdata.sec.service.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Collections;
import java.util.List;

public class TaskVO {
    private Long id;
    private String taskName;
    private String taskType;
    private String status;
    private String params;
    private boolean enabled;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    private List<TaskExecutionVO> executions;

    public TaskVO() { this.executions = Collections.emptyList(); }

    @JsonProperty("taskName")
    public String getTaskName() { return taskName; }
    public void setTaskName(String taskName) { this.taskName = taskName; }

    @JsonProperty("taskType")
    public String getTaskType() { return taskType; }
    public void setTaskType(String taskType) { this.taskType = taskType; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getParams() { return params; }
    public void setParams(String params) { this.params = params; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    @JsonProperty("createdBy")
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }

    @JsonProperty("createdAt")
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    @JsonProperty("updatedAt")
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    public List<TaskExecutionVO> getExecutions() { return executions; }
    public void setExecutions(List<TaskExecutionVO> executions) { this.executions = executions; }
}
