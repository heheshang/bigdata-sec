package com.bigdata.sec.common.es.delta;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;

@Component
public class DeltaMiningTracker {

    private static final Logger log = LoggerFactory.getLogger(DeltaMiningTracker.class);

    private final JdbcTemplate jdbc;

    public DeltaMiningTracker(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    public Instant getLastRun(String index, Long taskConfigId) {
        String sql = "SELECT es_delta_cursor FROM task_execution " +
                     "WHERE task_config_id = ? AND status = 'SUCCESS' " +
                     "ORDER BY finished_at DESC LIMIT 1";
        Instant cursor = jdbc.query(sql, (rs) -> {
            if (rs.next()) {
                Timestamp ts = rs.getTimestamp("es_delta_cursor");
                return ts != null ? ts.toInstant() : null;
            }
            return null;
        }, taskConfigId);
        log.info("Delta cursor for taskConfigId={}: {}", taskConfigId, cursor);
        return cursor;
    }

    public void recordRun(Long taskExecutionId, Instant cursor) {
        log.info("Recording delta cursor: executionId={} cursor={}", taskExecutionId, cursor);
        jdbc.update("UPDATE task_execution SET es_delta_cursor = ? WHERE id = ?",
            Timestamp.from(cursor), taskExecutionId);
    }
}