package com.bigdata.sec.service.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@Entity
@Table(name = "analysis_feedback")
public class AnalysisFeedbackEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "task_execution_id", nullable = false)
    private Long taskExecutionId;

    @Column(name = "entity_type", nullable = false, length = 16)
    private String entityType;

    @Column(name = "entity_value", nullable = false, length = 256)
    private String entityValue;

    @Column(nullable = false, length = 16)
    private String action;

    @Column(columnDefinition = "text")
    private String reason;

    @Column(name = "dismissed_by", nullable = false, length = 64)
    private String dismissedBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, columnDefinition = "timestamptz")
    private Instant createdAt;

    public AnalysisFeedbackEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTaskExecutionId() { return taskExecutionId; }
    public void setTaskExecutionId(Long taskExecutionId) { this.taskExecutionId = taskExecutionId; }
    public String getEntityType() { return entityType; }
    public void setEntityType(String entityType) { this.entityType = entityType; }
    public String getEntityValue() { return entityValue; }
    public void setEntityValue(String entityValue) { this.entityValue = entityValue; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getDismissedBy() { return dismissedBy; }
    public void setDismissedBy(String dismissedBy) { this.dismissedBy = dismissedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
