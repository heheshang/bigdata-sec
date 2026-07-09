package com.bigdata.sec.api.dto;

public class CreateTaskRequest {
    private String taskName;
    private String taskType;
    private String params;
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
