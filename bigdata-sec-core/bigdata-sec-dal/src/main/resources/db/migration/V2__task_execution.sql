CREATE TYPE task_status AS ENUM (
    'PENDING', 'QUEUED', 'RUNNING', 'AI_PENDING', 'PENDING_MANUAL_REVIEW', 'SUCCESS', 'FAILED', 'CANCELLED'
);
CREATE TABLE task_execution (
    id                BIGSERIAL PRIMARY KEY,
    task_config_id    BIGINT       NOT NULL REFERENCES task_config(id),
    status            task_status  NOT NULL DEFAULT 'PENDING',
    pipeline_id       VARCHAR(64),
    es_delta_cursor   TIMESTAMPTZ,            -- D5: persisted delta mining cursor
    es_query_params   JSONB,
    error_message     TEXT,
    resource_usage    JSONB,
    started_at        TIMESTAMPTZ,
    finished_at       TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_task_exec_status ON task_execution(status);
CREATE INDEX idx_task_exec_config ON task_execution(task_config_id);
