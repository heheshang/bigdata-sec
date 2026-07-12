# PRD: TaskConfig + Analysis repos + TaskConfigService 重构

## Goal

将 TaskConfigService（17处SQL）中的 JDBC 操作抽取到 TaskConfigRepository、AnalysisReportRepository、AnalysisFeedbackRepository。

## Files

- `TaskConfigService.java` (bigdata-sec-service)

## Acceptance Criteria

- [ ] `TaskConfigRepository` 创建在 `com.bigdata.sec.service.task.repository` 包下
- [ ] `AnalysisReportRepository` 创建在同包下
- [ ] `AnalysisFeedbackRepository` 创建在同包下
- [ ] TaskConfigService 的 `JdbcTemplate` 字段移除，改为注入三个 Repository
- [ ] 所有 RowMapper 迁移到对应 Repository
- [ ] 编译通过，业务逻辑不变
