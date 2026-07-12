package com.bigdata.sec.api.config.repository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class IdempotencyRepository {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyRepository.class);

    private final JdbcTemplate jdbc;

    public IdempotencyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Long findTaskConfigIdWithLock(String key) {
        return jdbc.query(
            "SELECT task_config_id FROM task_idempotency WHERE idempotency_key = ? FOR UPDATE",
            (rs) -> rs.next() ? rs.getLong(1) : null, key);
    }

    public void insertOnConflictDoNothing(String key) {
        jdbc.update(
            "INSERT INTO task_idempotency (idempotency_key, task_config_id, created_at) VALUES (?, -1, now()) ON CONFLICT DO NOTHING",
            key);
    }

    public void updateTaskConfigId(String key, Long taskConfigId) {
        jdbc.update("UPDATE task_idempotency SET task_config_id = ? WHERE idempotency_key = ? AND task_config_id = -1",
            taskConfigId, key);
    }
}
