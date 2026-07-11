package com.bigdata.sec.service.task;

import com.bigdata.sec.service.dto.CreateTaskRequest;
import com.bigdata.sec.service.dto.TaskVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

@Service
public class TaskConfigService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final JdbcTemplate jdbc;

    public TaskConfigService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Long createTask(CreateTaskRequest req, String createdBy) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO task_config (task_name, task_type, params, cron_expr, enabled, created_by, created_at, updated_at) VALUES (?, ?, ?::jsonb, ?, false, ?, now(), now())",
                Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, req.getTaskName());
            ps.setString(2, req.getTaskType());
            ps.setString(3, req.getParams() != null ? req.getParams() : "{}");
            ps.setString(4, req.getCronExpr());
            ps.setString(5, createdBy);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    public TaskVO getTaskById(Long id) {
        List<TaskVO> tasks = jdbc.query(
            "SELECT tc.id, tc.task_name, tc.task_type, tc.created_at, " +
            "COALESCE(te.status, 'PENDING') AS status " +
            "FROM task_config tc " +
            "LEFT JOIN LATERAL (SELECT status FROM task_execution WHERE task_config_id = tc.id ORDER BY id DESC LIMIT 1) te ON true " +
            "WHERE tc.id = ?",
            (rs, rowNum) -> {
                TaskVO vo = new TaskVO();
                vo.setId(rs.getLong("id"));
                vo.setTaskName(rs.getString("task_name"));
                vo.setTaskType(rs.getString("task_type"));
                vo.setStatus(rs.getString("status"));
                Timestamp ts = rs.getTimestamp("created_at");
                if (ts != null) vo.setCreatedAt(ts.toInstant());
                return vo;
            }, id);
        return tasks.isEmpty() ? null : tasks.get(0);
    }

    public Page<TaskVO> listTasks(int page, int size) {
        int offset = page * size;
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM task_config", Integer.class);
        if (total == null) total = 0;
        List<TaskVO> items = jdbc.query(
            "SELECT tc.id, tc.task_name, tc.task_type, tc.created_at, " +
            "COALESCE(te.status, 'PENDING') AS status " +
            "FROM task_config tc " +
            "LEFT JOIN LATERAL (SELECT status FROM task_execution WHERE task_config_id = tc.id ORDER BY id DESC LIMIT 1) te ON true " +
            "ORDER BY tc.id DESC LIMIT ? OFFSET ?",
            (rs, rowNum) -> {
                TaskVO vo = new TaskVO();
                vo.setId(rs.getLong("id"));
                vo.setTaskName(rs.getString("task_name"));
                vo.setTaskType(rs.getString("task_type"));
                vo.setStatus(rs.getString("status"));
                Timestamp ts = rs.getTimestamp("created_at");
                if (ts != null) vo.setCreatedAt(ts.toInstant());
                return vo;
            }, size, offset);
        return new PageImpl<>(items, Pageable.ofSize(size).withPage(page), total);
    }

    public List<Map<String, Object>> getExecutionsByTaskConfigId(Long taskConfigId) {
        return jdbc.queryForList(
            "SELECT * FROM task_execution WHERE task_config_id = ? ORDER BY id DESC", taskConfigId);
    }

    public void createReport(Long taskExecutionId, String reportType, String title,
                             String summary, String threatLevel, String evidencePath, String rawResult) {
        jdbc.update(
            "INSERT INTO analysis_report (task_execution_id, report_type, title, summary, threat_level, evidence_path, raw_result, created_at) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, now())",
            taskExecutionId, reportType, title, summary, threatLevel, evidencePath, rawResult);
    }

    public Long createChildExecution(Long parentExecutionId, Long taskConfigId, int miningDepth) {
        return jdbc.queryForObject(
            "INSERT INTO task_execution (task_config_id, status, mining_depth, started_at, created_at) " +
            "VALUES (?, 'DRILL_DOWN', ?, now(), now()) RETURNING id",
            Long.class, taskConfigId, miningDepth);
    }

    public void appendDrillDownReport(Long taskExecutionId, Map<String, Object> drillReport) {
        try {
            String drillJson = MAPPER.writeValueAsString(drillReport);
            jdbc.update(
                "UPDATE analysis_report SET raw_result = jsonb_set(" +
                "  COALESCE(raw_result, '{}'::jsonb), '{drill_down_reports}', " +
                "  COALESCE(raw_result->'drill_down_reports', '[]'::jsonb) || ?::jsonb" +
                ") WHERE task_execution_id = ?",
                drillJson, taskExecutionId);
        } catch (Exception e) {
            throw new RuntimeException("Failed to append drill-down report for execution " + taskExecutionId, e);
        }
    }

    public Map<String, Object> getReportById(Long id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT * FROM analysis_report WHERE id = ?", id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void updateExecutionStatus(Long executionId, String status) {
        jdbc.update(
            "UPDATE task_execution SET status = ?, status_changed_at = now(), " +
            "finished_at = CASE WHEN ? IN ('SUCCESS','FAILED','CANCELLED') THEN now() ELSE finished_at END " +
            "WHERE id = ?",
            status, status, executionId);
    }

    public List<Map<String, Object>> listReports(Long taskId) {
        if (taskId != null) {
            return jdbc.queryForList(
                "SELECT ar.* FROM analysis_report ar JOIN task_execution te ON ar.task_execution_id = te.id WHERE te.task_config_id = ? ORDER BY ar.id DESC",
                taskId);
        }
        return jdbc.queryForList("SELECT * FROM analysis_report ORDER BY id DESC");
    }
}