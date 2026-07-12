# PRD: DeltaMiningExecutor 重构

## Goal

将 DeltaMiningExecutor（1处SQL）中的 JDBC 操作改为复用 AnalysisFeedbackRepository（来自 Child B）。

## Files

- `DeltaMiningExecutor.java` (bigdata-sec-common)

## Dependencies

- 依赖 Child B 完成（AnalysisFeedbackRepository 需已存在）

## Acceptance Criteria

- [ ] DeltaMiningExecutor 的 `JdbcTemplate` 移除，改为注入 `AnalysisFeedbackRepository`
- [ ] 编译通过，业务逻辑不变
