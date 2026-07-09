CREATE TABLE analysis_report (
    id                BIGSERIAL PRIMARY KEY,
    task_execution_id BIGINT       NOT NULL REFERENCES task_execution(id),
    report_type       VARCHAR(32)  NOT NULL,
    title             VARCHAR(256) NOT NULL,
    summary           TEXT,
    threat_level      VARCHAR(16),
    evidence_path     VARCHAR(512),
    raw_result        JSONB,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_report_exec ON analysis_report(task_execution_id);
