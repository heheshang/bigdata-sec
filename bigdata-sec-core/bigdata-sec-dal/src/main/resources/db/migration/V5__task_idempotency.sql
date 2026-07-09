CREATE TABLE task_idempotency (
    idempotency_key VARCHAR(64) PRIMARY KEY,
    task_config_id  BIGINT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_idempotency_ttl ON task_idempotency(created_at)
    WHERE created_at < now() - INTERVAL '24 hours';
