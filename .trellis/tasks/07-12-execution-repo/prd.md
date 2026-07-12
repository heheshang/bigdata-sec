# PRD: TaskExecutionRepository + Orchestrator/TimeoutWatcher/Tracker 重构

## Goal

将 TaskOrchestrator（11处SQL）、TaskTimeoutWatcher（2处SQL）、DeltaMiningTracker（2处SQL）中的 JDBC 操作抽取到 TaskExecutionRepository。

## Files

- `TaskOrchestrator.java` (bigdata-sec-service)
- `TaskTimeoutWatcher.java` (bigdata-sec-service)
- `DeltaMiningTracker.java` (bigdata-sec-common)

## Acceptance Criteria

- [ ] `TaskExecutionRepository` 创建在 `com.bigdata.sec.service.task.repository` 包下
- [ ] TaskOrchestrator 的 `JdbcTemplate` 移除，改为注入 TaskExecutionRepository（+ TaskConfigRepository）
- [ ] TaskTimeoutWatcher 的 `JdbcTemplate` 移除，改为注入 TaskExecutionRepository
- [ ] DeltaMiningTracker 的 `JdbcTemplate` 和 `DataSource` 移除，改为注入 TaskExecutionRepository
- [ ] 编译通过，业务逻辑不变
