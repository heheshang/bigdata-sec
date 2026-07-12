package com.bigdata.sec.service.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "analysis_report")
public class AnalysisReportEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "task_execution_id", nullable = false)
    private Long taskExecutionId;

    @Column(name = "report_type", nullable = false, length = 32)
    private String reportType;

    @Column(nullable = false, length = 256)
    private String title;

    @Column(columnDefinition = "text")
    private String summary;

    @Column(name = "threat_level", length = 16)
    private String threatLevel;

    @Column(name = "evidence_path", length = 512)
    private String evidencePath;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_result", columnDefinition = "jsonb")
    private String rawResult;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, columnDefinition = "timestamptz")
    private Instant createdAt;

    public AnalysisReportEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTaskExecutionId() { return taskExecutionId; }
    public void setTaskExecutionId(Long taskExecutionId) { this.taskExecutionId = taskExecutionId; }
    public String getReportType() { return reportType; }
    public void setReportType(String reportType) { this.reportType = reportType; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getThreatLevel() { return threatLevel; }
    public void setThreatLevel(String threatLevel) { this.threatLevel = threatLevel; }
    public String getEvidencePath() { return evidencePath; }
    public void setEvidencePath(String evidencePath) { this.evidencePath = evidencePath; }
    public String getRawResult() { return rawResult; }
    public void setRawResult(String rawResult) { this.rawResult = rawResult; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
