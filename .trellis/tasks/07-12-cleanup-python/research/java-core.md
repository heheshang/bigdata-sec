# Research: Java Backend Core (bigdata-sec-core)

- **Query**: Comprehensive exploration of the Java backend module
- **Scope**: Internal (full codebase search)
- **Date**: 2026-07-12

## 1. Project Structure

### Module Hierarchy

```
bigdata-sec (parent)                          pom.xml
├── bigdata-sec-core (aggregator)             bigdata-sec-core/pom.xml
│   ├── bigdata-sec-api                       Spring Boot application entry
│   ├── bigdata-sec-common                    Shared utilities (ES, evidence)
│   ├── bigdata-sec-dal                       DB migrations only (Flyway)
│   └── bigdata-sec-service                   Business logic layer
└── bigdata-sec-spark                         SBT-based Spark module (separate)
```

**Key configuration:**
- **Spring Boot 3.2.0**, Java 17 (`pom.xml:16`)
- Base package: `com.bigdata.sec`
- Database: PostgreSQL (via `pom.xml:37`)
- `sec-common` depends on: ES Java client 8.11.0, Resilience4j CircuitBreaker 2.2.0

### Dependency Graph (Module)

```
bigdata-sec-api
  └── bigdata-sec-service
        ├── bigdata-sec-common   (ES client, evidence utils, circuit breaker)
        └── bigdata-sec-dal      (Flyway migrations only)
```

---

## 2. Application Entry Point

**File:** `bigdata-sec-api/src/main/java/com/bigdata/sec/api/SecApplication.java`

```java
@SpringBootApplication(scanBasePackages = "com.bigdata.sec")
@EnableAsync
public class SecApplication { ... }
```

- Line 7: Global component scan across all sub-modules
- Line 8: Enables Spring async method execution

---

## 3. REST Controllers

### 3.1 TaskController — `/api/v1/tasks`

**File:** `bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/TaskController.java`

| Endpoint | HTTP Method | Path | Description |
|---|---|---|---|
| `createTask` | POST | `/api/v1/tasks` | Create a new task config (body: `CreateTaskRequest`, header: `Idempotency-Key` optional) |
| `startTask` | POST | `/api/v1/tasks/{id}/start` | Trigger async execution by orchestrator |
| `reviewTask` | POST | `/api/v1/tasks/{id}/review` | Manual review: `?action=approve|dismiss` + `reason` + `dismissedBy` |
| `cancelTask` | POST | `/api/v1/tasks/{id}/cancel` | Cancel running/queued executions |
| `getTask` | GET | `/api/v1/tasks/{id}` | Get task config + latest execution(s) |
| `listTasks` | GET | `/api/v1/tasks?page=0&size=20` | Paginated task listing |

**Key behaviors:**
- Lines 38-50: Create task → insert into `task_config`, then update idempotency record
- Lines 52-57: Start task → calls `orchestrator.executeTask(id)` (async)
- Lines 59-84: Review task → validates status == `PENDING_MANUAL_REVIEW`, routes to `taskConfigService.reviewExecution()`
- Lines 86-100: Cancel → iterates executions, kills pipeline via `sparkJobKiller`
- Lines 113-119: List tasks uses Spring Data `Page` with `LEFT JOIN LATERAL` for latest status

### 3.2 CallbackController — `/api/v1/hunt/tasks`

**File:** `bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/CallbackController.java`

| Endpoint | HTTP Method | Path | Description |
|---|---|---|---|
| `handleCallback` | POST | `/api/v1/hunt/tasks/{taskId}/callback?status=mining_done` | Airflow DAG completion callback |

**Key behaviors:**
- Line 44: HMAC secret via `airflow.callback.secret` (default dev-only secret)
- Lines 71-78: Validates `X-Signature` header (HMAC-SHA256 of `taskId+status`)
- Lines 96-117: On `mining_done` → triggers `agentBundleService.processBundles()` async
- Lines 118-128: On `mining_failed` → updates execution status to `FAILED`
- Lines 145-163: `isValidSignature()` — HMAC-SHA256 verification
- Lines 171-178: `extractExecutionId()` — parses optional `execution_id` from body

### 3.3 ReportController — `/api/v1/reports`

**File:** `bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/ReportController.java`

| Endpoint | HTTP Method | Path | Description |
|---|---|---|---|
| `getReport` | GET | `/api/v1/reports/{id}` | Get analysis report by ID |
| `listReports` | GET | `/api/v1/reports?taskId=` | List all reports, optionally filtered by task config ID |

---

## 4. Configuration Classes

### 4.1 AppConfig

**File:** `bigdata-sec-api/src/main/java/com/bigdata/sec/api/config/AppConfig.java`
- Lines 11-17: `RestTemplate` bean with 10s connect, 30s read timeout

### 4.2 EsClientConfig

**File:** `bigdata-sec-api/src/main/java/com/bigdata/sec/api/config/EsClientConfig.java`
- Lines 20-27: Configurable via `elasticsearch.hosts`, `.username`, `.password`
- Lines 29-43: Builds `ElasticsearchClient` using Java REST Client with optional basic auth

### 4.3 WebConfig

**File:** `bigdata-sec-api/src/main/java/com/bigdata/sec/api/config/WebConfig.java`
- Line 17: Registers `IdempotencyInterceptor` on `/api/v1/tasks/**`

### 4.4 IdempotencyInterceptor

**File:** `bigdata-sec-api/src/main/java/com/bigdata/sec/api/config/IdempotencyInterceptor.java`
- Lines 30-63: Intercepts POST requests with `Idempotency-Key` header
  - Validates key length ≤ 255
  - SELECT ... FOR UPDATE pessimistic lock on `task_idempotency`
  - Returns existing `task_config_id` if key already seen
  - Otherwise inserts placeholder with `task_config_id = -1`
  - Transactional: entire flow in same transaction (line 29)

### 4.5 AsyncConfig

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/config/AsyncConfig.java`
- Lines 14-24: `"taskExecutor"` bean — core pool 4, max 8, queue 100, CallerRunsPolicy

---

## 5. Task State Machine

### TaskState Enum

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskState.java`

**States:**
```
PENDING → QUEUED → RUNNING → AI_PENDING → PENDING_MANUAL_REVIEW → SUCCESS/FAILED
                                                                  ↘ SUCCESS (auto)
PENDING, QUEUED, RUNNING → CANCELLED (at any point)
```

**Defined transitions (lines 9-18):**

| From | To |
|---|---|
| `PENDING` | `QUEUED`, `CANCELLED` |
| `QUEUED` | `RUNNING`, `CANCELLED` |
| `RUNNING` | `AI_PENDING`, `PENDING_MANUAL_REVIEW`, `SUCCESS`, `FAILED`, `CANCELLED` |
| `AI_PENDING` | `PENDING_MANUAL_REVIEW`, `SUCCESS`, `FAILED` |
| `PENDING_MANUAL_REVIEW` | `SUCCESS`, `FAILED` |
| `SUCCESS` | (terminal) |
| `FAILED` | (terminal) |
| `CANCELLED` | (terminal) |

**Actual flow as implemented:**
```
PENDING (task_config just created)
  → RUNNING (orchestrator.executeTask)
    → AI_PENDING (after ES mining, before Python agent)
      → PENDING_MANUAL_REVIEW (if risk=CRITICAL or requires_manual_review)
        → SUCCESS (analyst approves)
        → FAILED (analyst dismisses)
      → SUCCESS (auto, if LOW risk)
    → FAILED (any exception/timeout)
  → CANCELLED (user cancel)
```

### Test Coverage

**File:** `bigdata-sec-service/src/test/java/com/bigdata/sec/service/task/TaskStateMachineTest.java`
- Lines 9-17: Valid transitions verified
- Lines 21-26: Invalid transitions verified (terminal states can't go back)
- Lines 29-33: `PENDING_MANUAL_REVIEW` → SUCCESS/FAILED only

---

## 6. TaskOrchestrator — Core Async Task Engine

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskOrchestrator.java`

### Flow: `executeTask(taskConfigId)` (line 58)

```
1. Query task_config by ID (line 63)
2. Resolve ES index name from task_type (line 66): "sec-{taskType}-*"
3. INSERT task_execution with status=RUNNING (line 68-70)
4. Update execution: set pipeline_id="local-{id}" (line 73-75)
5. Set index_type on execution (line 77-78)
6. Execute ES delta mining → hits (line 80)
7. Compress evidence to gzipped JSONL (line 83-89)
8. Update status → AI_PENDING, persist delta cursor (line 91-93)
9. Call Python agent analysis (line 95-97)
10. Determine threat level + manual review requirement (lines 99-100)
11. Create analysis_report (lines 102-110)
12. Conditionally trigger drill-down (line 112)
13. If requires_review → PENDING_MANUAL_REVIEW (lines 114-117)
    Else → SUCCESS (lines 118-122)
14. On exception → FAILED with error_message (lines 127-132)
```

### Drill-Down Flow: `triggerDrillDown()` (line 157)

```
1. Extract high_risk_entities from analysis result (line 163)
2. Skip if threat level < HIGH (line 168-172)
3. Check MAX_DRILL_DOWN_DEPTH = 1 (line 174-175)
4. Create child execution with status=DRILL_DOWN (line 177-178)
5. Compute expanded time window: start-7d, end+1d (line 181)
6. Execute entity-specific ES mining (line 182-183)
7. If no drill events → SUCCESS early exit
8. Compress drill evidence → run Python agent → build drill report
9. Append drill report to parent via jsonb_set (line 192)
10. Mark child execution SUCCESS (line 194-195)
```

### Key Constants
- Line 33: `MAX_DRILL_DOWN_DEPTH = 1` (hardcoded, never reaches deeper than 1)
- Line 41: Evidence output dir: `task.evidence.output-dir` (default `/tmp/sec/evidence`)

### Cancel: `cancelTask(executionId, pipelineId)` (line 287)
- Kills Spark/YARN app via `SparkJobKiller`
- Updates status to `CANCELLED`

---

## 7. Service Classes

### 7.1 TaskConfigService

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskConfigService.java`

| Method | Description | Key SQL |
|---|---|---|
| `createTask(req, createdBy)` | Insert task_config row | INSERT with params::jsonb cast, returns generated key |
| `getTaskById(id)` | Get task + latest execution status (via LATERAL JOIN) | SELECT ... LEFT JOIN LATERAL ... |
| `listTasks(page, size)` | Paginated task list with latest status | LATERAL subquery, ORDER BY id DESC |
| `getExecutionsByTaskConfigId(id)` | All executions for a task | SELECT * WHERE task_config_id = ? |
| `createReport(executionId, type, title, summary, threatLevel, evidencePath, rawResult)` | Insert analysis report | INSERT with raw_result::jsonb |
| `createChildExecution(parentId, taskConfigId, miningDepth)` | INSERT child execution with DRILL_DOWN | INSERT ... RETURNING id |
| `appendDrillDownReport(executionId, drillReport)` | Append drill report to parent's raw_result | jsonb_set + array append |
| `getReportById(id)` | Get single report | SELECT * WHERE id = ? |
| `updateExecutionStatus(executionId, status)` | Update execution status + conditional finished_at | CASE WHEN terminal THEN now() |
| `listReports(taskId)` | List reports, optionally filtered by task | JOIN task_execution |
| `fetchHighRiskEntities(executionId)` | Parse high_risk_entities from raw_result JSON | Read raw_result, parse JSON |
| `reviewExecution(executionId, action, reason, dismissedBy)` | @Transactional review logic | Approve→SUCCESS, Dismiss→insert analysis_feedback + FAILED |

**Review logic (lines 202-230):**
- Validates current status = `PENDING_MANUAL_REVIEW`
- On `approve`: status → `SUCCESS`
- On `dismiss`: inserts each high-risk entity into `analysis_feedback`, then status → `FAILED`

### 7.2 TaskTimeoutWatcher

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskTimeoutWatcher.java`

- Lines 21-22: `RUNNING_TIMEOUT = 2 hours`, `AI_PENDING_TIMEOUT = 30 minutes`
- Lines 29-31: `@PostConstruct` starts scheduler — checks every 5 minutes
- Lines 48-63: `checkTimeouts()` — bulk UPDATE executions that exceed deadlines, sets them to FAILED

### 7.3 SparkJobKiller

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/SparkJobKiller.java`
- Line 38: Calls YARN RM API: `PUT /ws/v1/cluster/apps/{appId}/state` with `{"state": "KILLED"}`
- Line 18: Config: `yarn.resource-manager.url` (may be empty → skip)

### 7.4 AirflowClient

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/pipeline/AirflowClient.java`
- Lines 30-39: Config via `airflow.base-url`, `.username`, `.password`
- Line 52: `triggerDag(dagId, conf)` → POST `/api/v1/dags/{dagId}/dagRuns`
- Line 81: `getDagRunStatus(dagId, dagRunId)` → GET .../dagRuns/{dagRunId}
- Line 111: `getTaskInstances(dagId, dagRunId)` → GET .../taskInstances
- Lines 135-144: Basic auth header building

### 7.5 AgentBundleService

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/evidence/AgentBundleService.java`
- Lines 54-135: `processBundles(taskId, executionId)` — main entry from CallbackController
  1. Read bundles from HDFS via `HdfsBundleReader`
  2. Merge bundles into consolidated input (up to 200 events)
  3. Write merged input to temp file
  4. Call Python AI agent
  5. Save report via `taskConfigService.createReport()`
  6. Update execution status (PENDING_MANUAL_REVIEW if fallback/high risk)

---

## 8. PythonAgentClient — How It Calls the Python Agent

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/agent/PythonAgentClient.java`

### Architecture
- Line 24: Python project path: `python.agent.path` (default `bigdata-sec-python`)
- Line 27: Max events per analysis: `python.agent.max-events` (default 50)
- **Does NOT use HTTP/REST** — spawns a subprocess

### `analyze(taskId, indexType, evidenceFile, totalEvents)` — Line 30

```
1. Read evidence from gzipped JSONL file (lines 32, 71-92)
2. Sample: if events > maxEvents(50), take first 50 (lines 33-35)
3. Build JSON input with task_id, index_type, events, total_events (lines 37, 94-101)
4. Resolve script path: {project}/bigdata_sec/agent/run_agent.py or {project}/run_agent.py (lines 39, 103-109)
5. Spawn "python3 run_agent.py --input <json>" subprocess (lines 45-48)
6. Read stdout → parse as JSON result (line 64)
7. On any failure → fallbackAnalysis() mock result (lines 111-122)
```

### Evidence Reading (lines 71-92)
- Reads gzipped JSONL (or falls back to plain JSON)
- Each line is a JSON object → deserialized into `Map<String, Object>`

### Fallback Analysis (lines 111-122)
Returns a mock analysis with:
- `THREAT_SUMMARY`: "No LLM available"
- `RISK_ASSESSMENT`: "LOW"
- `fallback`: true
- `requires_manual_review`: false

---

## 9. DeltaMiningExecutor — ES Delta Mining

**File:** `bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningExecutor.java`

### 9.1 executeDeltaMine(index, taskConfigId, executionId) — Line 225

**Purpose:** Incremental mining — fetch all documents newer than last cursor

```
1. Get last run cursor from DeltaMiningTracker (line 233)
2. Open Point-In-Time (PIT) on index, 5m keepalive (line 238-239)
3. Scroll using search_after with range query: @timestamp >= since (line 251-252)
4. Page size: 5000 (line 254)
5. Max empty page retries: 3 (line 264)
6. Close PIT (line 281)
7. Record cursor after completion (line 274)
```

### 9.2 executeEntityMine(taskId, entities, timeStart, timeEnd) — Line 113

**Purpose:** Targeted search for specific entities across all security indices

```
1. Filter dismissed entities from analysis_feedback (line 115)
2. For each entity × each index (19 index patterns):
   a. Open PIT
   b. Bool query: should match src_ip|hostname|user_name + optional time range
   c. Scroll with search_after, page size 5000
   d. Deduplicate by _fingerprint field
   e. Close PIT
3. Run inside circuit breaker (line 119)
```

### 9.3 ALL_INDICES (lines 33-38)

19 index patterns covering the security data model:
`sec-host-*`, `sec-network-*`, `sec-app-*`, `sec-audit-*`, `sec-auth-*`,
`sec-dns-*`, `sec-proxy-*`, `sec-firewall-*`, `sec-process-*`, `sec-file-*`,
`sec-registry-*`, `sec-cloud-*`, `sec-container-*`, `sec-kubernetes-*`,
`sec-threat-*`, `sec-alert-*`, `sec-vulnerability-*`, `sec-email-*`, `sec-dlp-*`

### 9.4 EntityFilter inner class (lines 40-63)

Fields: `type` (ip|hostname|user), `value`, `eventCount`, `indicesSeen`

### 9.5 Thread Pool (lines 88-92)

Dedicated thread pool: core 4, max 8, queue 100, CallerRunsPolicy

---

## 10. DeltaMiningTracker

**File:** `bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningTracker.java`

- Line 23: `getLastRun(index, taskConfigId)` — queries last successful execution's `es_delta_cursor`
- Line 38: `recordRun(taskExecutionId, cursor)` — stores cursor in `task_execution.es_delta_cursor`

---

## 11. Evidence Utilities

### 11.1 EvidenceFieldFilter

**File:** `bigdata-sec-common/src/main/java/com/bigdata/sec/common/evidence/EvidenceFieldFilter.java`

- Lines 17-21: `CORE_FIELDS` — only 11 fields are preserved: `@timestamp`, `device_id`, `event_type`, `risk_level`, `src_ip`, `dst_ip`, `src_port`, `dst_port`, `protocol`, `user_name`, `process_name`, `process_id`, `file_path`, `file_hash`
- Lines 44-57: Dedup by SHA-256 of `raw_log` or `message` field content
- Line 27: LRU dedup cache cap: 100,000 entries

### 11.2 EvidenceBundleCompressor

**File:** `bigdata-sec-common/src/main/java/com/bigdata/sec/common/evidence/EvidenceBundleCompressor.java`

- Line 28: `compressToJsonLines()` — filters fields, deduplicates, writes gzipped JSONL
- Line 32: File naming: `evidence_{taskId}_{indexType}_{yyyyMMdd}.jsonl.gz`
- Lines 53-66: `estimateCompressionRatio()` — samples compression benefit

### 11.3 AgentBundle DTO

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/evidence/AgentBundle.java`

Nested DTOs:
- `Entity` (line 73): `type` (ip|hostname|user) + `value`, with equals/hashCode
- `Statistics` (line 103): `eventCount`, `uniqueDestIps`, `dataTransferBytes`
- `TimelineEvent` (line 126): `ts`, `index`, `eventType`, `sourceIp`, `destinationIp`, `action`, `message`

### 11.4 HdfsBundleReader

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/evidence/HdfsBundleReader.java`

- Line 33: Base path: `hdfs.bundles.base-path` (default `/tmp/hdfs_data/bundles`)
- Lines 45-81: Walks `{basePath}/{taskId}/` recursively for `.json` files
- Lines 87-107: Supports both single JSON object and JSON array per file
- Dev mode: reads from local filesystem (`file://`)

---

## 12. EsIndexManager

**File:** `bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/EsIndexManager.java`

| Method | Description |
|---|---|
| `applyIndexTemplate(name, mappingJson)` | PUT /_index_template/{name} via low-level REST client |
| `applyIlmPolicy(name, policyJson)` | PUT /_ilm/policy/{name} via low-level REST client |
| `bootstrapIndex(alias)` | Create {alias}-000001 with write alias, skip if exists |
| `rollover(alias)` | Rollover with conditions: max 50GB or 1 day |

---

## 13. Flyway Database Migrations

| Migration | Table/Changes | Key Columns |
|---|---|---|
| V1 | `task_config` | id, task_name, task_type, params(JSONB), cron_expr, enabled, created_by, timestamps |
| V2 | `task_execution` | id, task_config_id(FK), status(task_status enum), pipeline_id, es_delta_cursor, es_query_params, error_message, resource_usage, timestamps |
| V3 | `analysis_report` | id, task_execution_id(FK), report_type, title, summary, threat_level, evidence_path, raw_result(JSONB) |
| V4 | `audit_log` | id, user_id, action, target_type, target_id, detail(JSONB), ip_address(INET) |
| V5 | `task_idempotency` | idempotency_key(PK), task_config_id, created_at |
| V6 | `task_execution` alter | ADD COLUMN index_type, status_changed_at; backfill from started_at/created_at |
| V7 | `task_execution` alter | ADD COLUMN mining_depth DEFAULT 0 |
| V8 | `analysis_feedback` | id, task_execution_id(FK), entity_type, entity_value, action(dismiss), reason, dismissed_by |

**task_status enum (V2):** `PENDING, QUEUED, RUNNING, AI_PENDING, PENDING_MANUAL_REVIEW, SUCCESS, FAILED, CANCELLED`

---

## 14. DTOs

### CreateTaskRequest
**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/dto/CreateTaskRequest.java`
- Fields: `taskName` (required, max 128), `taskType` (required, max 32), `params` (max 65536), `cronExpr` (max 64)
- Uses `@NotBlank`, `@Size` Jakarta Validation

### TaskVO
**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/dto/TaskVO.java`
- Fields: id, taskName, taskType, status, params, enabled, createdBy, createdAt, updatedAt, executions(List)

### TaskExecutionVO
**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/dto/TaskExecutionVO.java`
- Fields: id, status, pipelineId, errorMessage, startedAt, finishedAt, createdAt

### DagRunResponse / DagRunState
**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/pipeline/DagRunResponse.java`
- Maps Airflow API: dag_run_id, dag_id, state, execution_date, start_date, end_date, conf

**File:** `bigdata-sec-service/src/main/java/com/bigdata/sec/service/pipeline/DagRunState.java`
- Enum: QUEUED, RUNNING, SUCCESS, FAILED

---

## 15. Resilience4j Circuit Breaker Configuration

**File:** `bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningExecutor.java` (lines 94-101)

```java
CircuitBreaker.of("es-mining",
    CircuitBreakerConfig.custom()
        .failureRateThreshold(50)           // 50% failure rate opens circuit
        .slidingWindowSize(20)              // Window of 20 calls
        .minimumNumberOfCalls(5)            // Min 5 calls before evaluating
        .permittedNumberOfCallsInHalfOpenState(3)  // 3 test calls to probe
        .waitDurationInOpenState(Duration.ofSeconds(30))  // 30s before half-open
        .build());
```

**Used in:**
- `executeDeltaMine()` — wraps the entire PIT-based mining flow (line 232)
- `executeEntityMine()` — wraps entity-specific mining (line 119)

---

## 16. Kafka / Event / Message Infrastructure

**Not found.** There is no Kafka, JMS, RabbitMQ, or any message queue dependency or usage anywhere in this module. The system relies entirely on:
- **Async execution** via Spring's `@Async` + `ThreadPoolTaskExecutor`
- **Direct JDBC** operations for state management
- **Subprocess invocation** for Python agent calls
- **HTTP callbacks** for Airflow DAG integration

---

## 17. Application Configuration Summary

**File:** `bigdata-sec-api/src/main/resources/application.yml`

| Key | Default | Purpose |
|---|---|---|
| `server.port` | 8080 | HTTP server |
| `spring.datasource.url` | jdbc:postgresql://localhost:5432/bigdata_sec | PostgreSQL via POSTGRES_URL env |
| `spring.flyway.enabled` | true | Flyway auto-migration |
| `elasticsearch.hosts` | http://localhost:9200 | ES via ES_HOSTS env |
| `task.evidence.output-dir` | /tmp/sec/evidence | Evidence output |
| `python.agent.path` | ../../bigdata-sec-python | Python project root |
| `python.agent.max-events` | 50 | Max events per analysis call |
| `airflow.base-url` | http://localhost:8081 | Airflow REST API |
| `airflow.callback.secret` | default-dev-secret... | HMAC signature secret |
| `hdfs.bundles.base-path` | /tmp/hdfs_data/bundles | Bundle storage path |

**Actuator (sec-common application.yml):** health, metrics, prometheus endpoints

---

## 18. Logging Configuration

**File:** `bigdata-sec-api/src/main/resources/logback-spring.xml`
- Async file appender (2048 queue, neverBlock)
- Rolling: daily, max 100MB/file, 30 day history, 5GB cap
- MDC context: `taskId`, `executionId` in log pattern
- `com.bigdata.sec` package at DEBUG level

---

## 19. Test Coverage

| Test File | What it Tests |
|---|---|
| `TaskStateMachineTest.java` | State transition validity (34 lines, 3 test methods) |
| `DeltaMiningExecutorTest.java` | Circuit breaker wiring (mock, 1 test) |
| `EsIndexManagerTest.java` | Index bootstrap, ILM policy, rollover (4 tests, mocks) |
| `EvidenceBundleCompressorTest.java` | Field filtering, dedup, compression, ratio estimation (4 tests) |

---

## 20. Caveats & Notable Findings

1. **No JPA entities or repositories** — The entire data layer uses `JdbcTemplate` with raw SQL. `spring-boot-starter-data-jpa` is declared in api/pom.xml but no JPA repositories exist. `spring-data-commons` is used only for `Page`/`Pageable` types.

2. **Kafka absent** — No event bus. Orchestration is synchronous within `@Async` methods.

3. **Drill-down depth hardcoded** — `MAX_DRILL_DOWN_DEPTH = 1` but `miningDepth` is always 0 (line 174-175), meaning the depth check `if (miningDepth >= MAX_DRILL_DOWN_DEPTH) return;` will always pass for depth 1 and block depth 2+. The first child gets depth=1, which equals MAX=1, so only one level of drill-down is possible.

4. **Pipeline ID is a placeholder** — `"local-" + executionId` (line 75) used instead of a real Airflow DAG run ID for the non-Airflow code path.

5. **Python agent fallback** — The `PythonAgentClient` gracefully degrades to mock analysis when the Python script is not found, keeping the system functional without LLM.

6. **HMAC secret is dev-only** — Default callback secret `default-dev-secret-change-in-production` is a security risk if deployed as-is.

7. **No explicit DAO/Repository classes** — All DB operations are in `TaskConfigService` (service layer) and scattered across components via `JdbcTemplate` injections.

8. **`bigdata-sec-dal` module** — Contains only Flyway migrations (8 SQL files), no Java source files.

9. **Line count summary**: ~1,500 lines of Java across all source files.

10. **Missing `status_changed_at` update in `startTask`** — The initial `@PostMapping("/{id}/start")` does not set `status_changed_at` when transitioning from PENDING to the first execution INSERT.
