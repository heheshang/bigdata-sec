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

    /**
     * 查询指定 taskConfig + indexType 最近一次 SUCCESS 执行的增量游标。
     * <p>index 参数为 ES 索引通配符（如 sec-host-*），方法自动剥离前缀以匹配
     * task_execution.index_type 字段（如 host）。
     */
    public Instant findLastSuccessDeltaCursor(String index, Long taskConfigId) {
        String indexType = index.replaceAll("^sec-|-\\*$", "");
        String sql = "SELECT es_delta_cursor FROM task_execution " +
                     "WHERE task_config_id = ? AND index_type = ? AND status = 'SUCCESS' " +
                     "ORDER BY finished_at DESC LIMIT 1";
        return jdbc.query(sql, (rs) -> {
            if (rs.next()) {
                Timestamp ts = rs.getTimestamp("es_delta_cursor");
                return ts != null ? ts.toInstant() : null;
            }
            return null;
        }, taskConfigId, indexType);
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
