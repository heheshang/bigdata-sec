package com.bigdata.sec.common.es.delta;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;

@Component
public class DeltaMiningTracker {

    private final JdbcTemplate jdbc;

    public DeltaMiningTracker(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    public Instant getLastRun(String index, Long taskConfigId) {
        String sql = "SELECT es_delta_cursor FROM task_execution " +
                     "WHERE task_config_id = ? AND status = 'SUCCESS' " +
                     "ORDER BY finished_at DESC LIMIT 1";
        return jdbc.query(sql, (rs) -> {
            if (rs.next()) {
                Timestamp ts = rs.getTimestamp("es_delta_cursor");
                return ts != null ? ts.toInstant() : null;
            }
            return null;
        }, taskConfigId);
    }

    public void recordRun(Long taskExecutionId, Instant cursor) {
        jdbc.update("UPDATE task_execution SET es_delta_cursor = ? WHERE id = ?",
            Timestamp.from(cursor), taskExecutionId);
    }
}
