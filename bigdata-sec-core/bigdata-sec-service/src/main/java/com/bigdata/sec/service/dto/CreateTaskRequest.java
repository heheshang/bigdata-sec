package com.bigdata.sec.service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class CreateTaskRequest {

    @NotBlank(message = "taskName is required")
    @Size(max = 128, message = "taskName must not exceed 128 characters")
    private String taskName;

    @NotBlank(message = "taskType is required")
    @Size(max = 32, message = "taskType must not exceed 32 characters")
    private String taskType;

    @Size(max = 65536, message = "params must not exceed 65536 characters")
    private String params;

    @Size(max = 64, message = "cronExpr must not exceed 64 characters")
    private String cronExpr;

    public String getTaskName() { return taskName; }
    public void setTaskName(String taskName) { this.taskName = taskName; }
    public String getTaskType() { return taskType; }
    public void setTaskType(String taskType) { this.taskType = taskType; }
    public String getParams() { return params; }
    public void setParams(String params) { this.params = params; }
    public String getCronExpr() { return cronExpr; }
    public void setCronExpr(String cronExpr) { this.cronExpr = cronExpr; }
}
