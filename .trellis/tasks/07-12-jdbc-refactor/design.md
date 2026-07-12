# Design: JDBC Service+Repo Refactoring

## Architecture

```
Before:                     After:
Controller → JdbcTemplate   Controller → Service → Repository → JdbcTemplate
Service → JdbcTemplate      Component  → Repository → JdbcTemplate
Component → JdbcTemplate
```

## Repository Breakdown

### 1. TaskConfigRepository

Package: `com.bigdata.sec.service.task.repository` (under bigdata-sec-service)

Methods:
- `findById(Long id) → TaskConfig`
- `findAll(int page, int size) → PageResult<TaskConfig>`
- `countAll() → int`
- `create(TaskConfig config) → Long` (GeneratedKeyHolder)

RowMapper: `TaskConfigRowMapper` (moved from TaskConfigService)

SQL statements migrated:
- `UPDATE task_config SET ... WHERE id = ?` (from TaskConfigService line 38-48)
- `SELECT ... FROM task_config t LEFT JOIN ...` (line 55-76)
- `SELECT COUNT(*) FROM task_config` (line 105)
- Paginated query with LEFT JOIN (line 107-122)

### 2. TaskExecutionRepository

Package: `com.bigdata.sec.service.task.repository`

Methods:
- `create(TaskExecution execution) → Long` (RETURNING id)
- `findByTaskConfigId(Long taskConfigId) → List<Map<String, Object>>`
- `updateStatus(Long id, String status)`
- `updateStatusByConfigIdAndStatus(Long configId, String fromStatus, String toStatus, String errorMsg)`
- `updateDeltaCursor(Long id, String cursor)`
- `updateIndexType(Long id, String indexType)`
- `updatePipelineId(Long id, String pipelineId)`
- `findLatestDeltaCursor(Long taskConfigId) → String`
- `findRunningExpired(Instant deadline) → int` (timeout batch update)
- `findAiPendingExpired(Instant deadline) → int` (timeout batch update)

SQL statements migrated:
- From TaskOrchestrator: all 11 operations on task_execution
- From TaskTimeoutWatcher: 2 batch timeout updates
- From TaskConfigService: execution queries (line 84-100, 127-128)
- From DeltaMiningTracker: delta cursor query and update

### 3. IdempotencyRepository

Package: `com.bigdata.sec.api.config.repository` (or under service)

Methods:
- `findTaskConfigIdWithLock(String key) → Long`
- `upsert(String key)`

SQL statements migrated:
- From IdempotencyInterceptor: SELECT FOR UPDATE + INSERT ON CONFLICT
- From TaskController: UPDATE task_idempotency SET task_config_id = ?

### 4. AnalysisReportRepository

Package: `com.bigdata.sec.service.task.repository`

Methods:
- `create(Long taskExecutionId, String type, String rawResult)`
- `findById(Long id) → Map<String, Object>`
- `findByTaskExecutionId(Long executionId) → List<Map<String, Object>>`
- `findAllOrderByIdDesc() → List<Map<String, Object>>`
- `findHighRiskRawResults() → List<Map<String, Object>>`
- `appendRawResult(Long id, String jsonPath, String value)` (jsonb_set)

SQL statements migrated:
- From TaskConfigService: all operations on analysis_report

### 5. AnalysisFeedbackRepository

Package: `com.bigdata.sec.service.task.repository`

Methods:
- `create(Long taskExecutionId, String entityValue, String action, String detail)`
- `findDistinctDismissedEntities() → List<String>`

SQL statements migrated:
- From TaskConfigService: INSERT into analysis_feedback
- From DeltaMiningExecutor: SELECT DISTINCT entity_value WHERE action = 'dismiss'

## Package Structure

```
bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/
├── TaskConfigService.java          ← inject Repositories, remove JdbcTemplate
├── TaskOrchestrator.java           ← inject Repositories, remove JdbcTemplate
├── TaskTimeoutWatcher.java          ← inject Repositories, remove JdbcTemplate
└── repository/
    ├── TaskConfigRepository.java
    ├── TaskExecutionRepository.java
    ├── AnalysisReportRepository.java
    └── AnalysisFeedbackRepository.java

bigdata-sec-api/src/main/java/com/bigdata/sec/api/
├── controller/TaskController.java  ← inject IdempotencyRepository, remove JdbcTemplate
├── config/IdempotencyInterceptor.java ← inject IdempotencyRepository, remove JdbcTemplate
└── config/repository/
    └── IdempotencyRepository.java

bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/
├── DeltaMiningExecutor.java        ← inject AnalysisFeedbackRepository, remove JdbcTemplate
└── DeltaMiningTracker.java         ← inject TaskExecutionRepository, remove JdbcTemplate
```

## Transaction Boundaries

- `@Transactional` on Service methods (unchanged)
- Repository methods are non-transactional (rely on caller)
- `IdempotencyInterceptor`'s FOR UPDATE lock relies on existing transaction from Controller layer

## Migration Notes

- `RowMapper` classes move with the SQL to each Repository
- `NamedParameterJdbcTemplate` pattern: keep as-is; consider migrating to `NamedParameterJdbcTemplate` where `?` placeholders are used
- The `connection -> { ... PreparedStatement ... }` callback in TaskConfigService.createTask() stays as `ConnectionCallback` inside TaskConfigRepository

## Risk Areas

- TaskOrchestrator uses atomic status transitions with implicit ordering; ensure Repository methods don't reorder or batch incorrectly
- IdempotencyInterceptor's FOR UPDATE lock in a pre-handle interceptor — the Repository method must expose the raw JdbcTemplate operation since transaction context is managed by the interceptor's caller chain
