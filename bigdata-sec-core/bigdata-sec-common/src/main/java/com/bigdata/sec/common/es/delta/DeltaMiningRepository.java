package com.bigdata.sec.common.es.delta;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
public class DeltaMiningRepository {

    private final JdbcTemplate jdbc;

    public DeltaMiningRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Instant findLastSuccessDeltaCursor(Long taskConfigId) {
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

    public void updateDeltaCursor(Long taskExecutionId, Instant cursor) {
        jdbc.update("UPDATE task_execution SET es_delta_cursor = ? WHERE id = ?",
            Timestamp.from(cursor), taskExecutionId);
    }

    public List<String> findDistinctDismissedEntityValues() {
        return jdbc.queryForList(
            "SELECT DISTINCT entity_value FROM analysis_feedback WHERE action = 'dismiss'", String.class);
    }
}
