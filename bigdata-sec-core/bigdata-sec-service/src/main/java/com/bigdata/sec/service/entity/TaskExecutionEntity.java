package com.bigdata.sec.service.entity;

import com.bigdata.sec.service.task.TaskState;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "task_execution")
public class TaskExecutionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "task_config_id", nullable = false)
    private Long taskConfigId;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "task_status", nullable = false)
    private TaskState status;

    @Column(name = "pipeline_id", length = 64)
    private String pipelineId;

    @Column(name = "es_delta_cursor", columnDefinition = "timestamptz")
    private Instant esDeltaCursor;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "es_query_params", columnDefinition = "jsonb")
    private String esQueryParams;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "resource_usage", columnDefinition = "jsonb")
    private String resourceUsage;

    @Column(name = "index_type", length = 32)
    private String indexType;

    @Column(name = "status_changed_at", columnDefinition = "timestamptz")
    private Instant statusChangedAt;

    @Column(name = "mining_depth")
    private Integer miningDepth;

    @Column(name = "started_at", columnDefinition = "timestamptz")
    private Instant startedAt;

    @Column(name = "finished_at", columnDefinition = "timestamptz")
    private Instant finishedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, columnDefinition = "timestamptz")
    private Instant createdAt;

    public TaskExecutionEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTaskConfigId() { return taskConfigId; }
    public void setTaskConfigId(Long taskConfigId) { this.taskConfigId = taskConfigId; }
    public TaskState getStatus() { return status; }
    public void setStatus(TaskState status) { this.status = status; }
    public String getPipelineId() { return pipelineId; }
    public void setPipelineId(String pipelineId) { this.pipelineId = pipelineId; }
    public Instant getEsDeltaCursor() { return esDeltaCursor; }
    public void setEsDeltaCursor(Instant esDeltaCursor) { this.esDeltaCursor = esDeltaCursor; }
    public String getEsQueryParams() { return esQueryParams; }
    public void setEsQueryParams(String esQueryParams) { this.esQueryParams = esQueryParams; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getResourceUsage() { return resourceUsage; }
    public void setResourceUsage(String resourceUsage) { this.resourceUsage = resourceUsage; }
    public String getIndexType() { return indexType; }
    public void setIndexType(String indexType) { this.indexType = indexType; }
    public Instant getStatusChangedAt() { return statusChangedAt; }
    public void setStatusChangedAt(Instant statusChangedAt) { this.statusChangedAt = statusChangedAt; }
    public Integer getMiningDepth() { return miningDepth; }
    public void setMiningDepth(Integer miningDepth) { this.miningDepth = miningDepth; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
