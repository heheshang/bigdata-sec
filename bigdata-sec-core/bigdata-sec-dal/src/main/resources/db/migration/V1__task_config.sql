CREATE TABLE task_config (
    id              BIGSERIAL PRIMARY KEY,
    task_name       VARCHAR(128) NOT NULL,
    task_type       VARCHAR(32)  NOT NULL,
    params          JSONB        NOT NULL DEFAULT '{}',
    cron_expr       VARCHAR(64),
    enabled         BOOLEAN      NOT NULL DEFAULT true,
    created_by      VARCHAR(64)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_task_config_type ON task_config(task_type);
