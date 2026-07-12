package com.bigdata.sec.service.task.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AnalysisReportRepository {

    private final JdbcTemplate jdbc;

    public AnalysisReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void appendDrillDownReport(Long taskExecutionId, String drillJson) {
        jdbc.update(
            "UPDATE analysis_report SET raw_result = jsonb_set(" +
            "  COALESCE(raw_result, '{}'::jsonb), '{drill_down_reports}', " +
            "  COALESCE(raw_result->'drill_down_reports', '[]'::jsonb) || ?::jsonb" +
            ") WHERE task_execution_id = ?",
            drillJson, taskExecutionId);
    }
}
