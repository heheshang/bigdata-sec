CREATE TABLE IF NOT EXISTS analysis_feedback (
    id                BIGSERIAL PRIMARY KEY,
    task_execution_id BIGINT       NOT NULL REFERENCES task_execution(id),
    entity_type       VARCHAR(16)  NOT NULL,
    entity_value      VARCHAR(256) NOT NULL,
    action            VARCHAR(16)  NOT NULL DEFAULT 'dismiss',
    reason            TEXT,
    dismissed_by      VARCHAR(64)  NOT NULL DEFAULT 'analyst',
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_feedback_entity ON analysis_feedback(entity_value);
CREATE INDEX IF NOT EXISTS idx_feedback_exec ON analysis_feedback(task_execution_id);
