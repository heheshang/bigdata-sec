package com.bigdata.sec.service.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

public class TaskExecutionVO {
    private Long id;
    private String status;

    @JsonProperty("pipelineId")
    private String pipelineId;

    @JsonProperty("errorMessage")
    private String errorMessage;

    @JsonProperty("startedAt")
    private Instant startedAt;

    @JsonProperty("finishedAt")
    private Instant finishedAt;

    @JsonProperty("createdAt")
    private Instant createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getPipelineId() { return pipelineId; }
    public void setPipelineId(String pipelineId) { this.pipelineId = pipelineId; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
