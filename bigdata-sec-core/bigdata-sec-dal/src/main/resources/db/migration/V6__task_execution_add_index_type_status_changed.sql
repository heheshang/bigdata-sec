ALTER TABLE task_execution ADD COLUMN IF NOT EXISTS index_type VARCHAR(32);
ALTER TABLE task_execution ADD COLUMN IF NOT EXISTS status_changed_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_task_exec_index_type ON task_execution(index_type);

UPDATE task_execution SET index_type = 'unknown' WHERE index_type IS NULL;
UPDATE task_execution SET status_changed_at = started_at WHERE status_changed_at IS NULL AND started_at IS NOT NULL;
UPDATE task_execution SET status_changed_at = created_at WHERE status_changed_at IS NULL;
