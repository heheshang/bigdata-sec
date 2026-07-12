# PRD: JDBC Service+Repo 模式重构

## Goal

将 `bigdata-sec-core` 中所有直接注入和使用 `JdbcTemplate` 的非 `@Repository` 类，按照已记录到 spec 的 Service+Repository 模式重构：Controller → Service → Repository → JDBC。

## Background

代码库中完全没有 `@Repository` 层。7 个类通过注入 `JdbcTemplate` 直接执行 SQL，违反了分层架构原则。

### 违规清单

| # | 类 | 注解 | 违规 SQL 数 | 所在模块 |
|---|------|--------|-------------|---------|
| 1 | `TaskController` | @RestController | 1 | bigdata-sec-api |
| 2 | `IdempotencyInterceptor` | @Component | 2 | bigdata-sec-api |
| 3 | `TaskConfigService` | @Service | 17 | bigdata-sec-service |
| 4 | `TaskOrchestrator` | @Service | 11 | bigdata-sec-service |
| 5 | `TaskTimeoutWatcher` | @Component | 2 | bigdata-sec-service |
| 6 | `DeltaMiningExecutor` | @Component | 1 | bigdata-sec-common |
| 7 | `DeltaMiningTracker` | @Component | 2 | bigdata-sec-common |

## Requirements

1. 新建 `@Repository` 类，按表/职责划分，承载所有 JDBC 操作
2. 现有 Service/Component/Controller 中的 `JdbcTemplate` 改为注入对应的 Repository
3. 确保 `@Transactional` 语义不变
4. 确保 `RowMapper` 和自定义类型转换（如 `?::task_status`）不变
5. 不改变业务逻辑

## Acceptance Criteria

- [ ] 所有 `@Repository` 类在正确的 package 下（`bigdata-sec-repository` 或对应模块的 `repository` 子包）
- [ ] TaskController、IdempotencyInterceptor、TaskConfigService、TaskOrchestrator、TaskTimeoutWatcher、DeltaMiningExecutor、DeltaMiningTracker 中不再有 `JdbcTemplate` 或 `DataSource` 直接注入
- [ ] 所有 Repository 类标注 `@Repository`
- [ ] 编译通过，单元测试通过

## Out of Scope

- 数据库 schema 变更
- 业务逻辑优化
- 新增功能

## Design Decision

**Repository 划分方案**：按表划分，共 5 个 Repository

| Repository | 对应表 | 调用方 |
|-----------|-------|--------|
| `TaskConfigRepository` | `task_config` | TaskConfigService, TaskOrchestrator |
| `TaskExecutionRepository` | `task_execution` | TaskOrchestrator, TaskTimeoutWatcher, TaskConfigService, DeltaMiningTracker |
| `IdempotencyRepository` | `task_idempotency` | TaskController, IdempotencyInterceptor |
| `AnalysisReportRepository` | `analysis_report` | TaskConfigService |
| `AnalysisFeedbackRepository` | `analysis_feedback` | TaskConfigService, DeltaMiningExecutor |
