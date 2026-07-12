# Research: Core Java Files — Chinese Comment Audit

- **Query**: Identify all core Java source files that should receive Chinese comments
- **Scope**: Internal (codebase exploration)
- **Date**: 2026-07-12

## Findings

### Summary

52 Java files examined across 3 modules (api, service, common). **All files currently have NO Chinese comments** — most have zero Javadoc comments, and a few have English Javadoc only. Files are sorted below by **importance** (business logic complexity, orchestrator role, pipeline criticality).

---

## TIER 1 — Core Business Logic (Highest Priority)

These files contain the primary domain logic — task orchestration, state machines, ES mining, and AI pipeline coordination.

### 1. `TaskOrchestrator.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskOrchestrator.java` |
| **Lines** | 285 |
| **Current comments** | **None** — zero Javadoc, zero inline Chinese |
| **Role** | The central task execution engine. Orchestrates the full pipeline: ES delta mining → evidence compression → Python AI agent call → report creation → drill-down trigger. All async via `@Async`. The single most important file in the project. |
| **Key methods** | `executeTask()` (main pipeline), `triggerDrillDown()` (recursive entity deep-dive), `extractEntitiesFromAnalysis()`, `computeExpandedWindow()`, `runDrillPipeline()` |
| **Recommendation** | **Highest priority.** Add Chinese comments describing: the pipeline stages (delta mine → compress → AI analyze → report → drill-down), the state transition logic (RUNNING → AI_PENDING → PENDING_MANUAL_REVIEW/SUCCESS/FAILED), drill-down expansion semantics (7d before / 1d after window), and the fallback/review decision criteria. |

---

### 2. `TaskConfigService.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskConfigService.java` |
| **Lines** | 239 |
| **Current comments** | **None** |
| **Role** | CRUD service for task configs + executions + reports + feedback. Contains `createTask()`, `createReport()`, `reviewExecution()` (approve/dismiss logic), `fetchHighRiskEntities()`, drill-down child execution creation, and paginated listing. Bridges entity persistence to the orchestrator and controllers. |
| **Key methods** | `createTask()`, `createReport()`, `createChildExecution()`, `appendDrillDownReport()`, `reviewExecution()`, `fetchHighRiskEntities()`, `getExecutionsByTaskConfigId()` |
| **Recommendation** | **High priority.** Add Chinese comments for: the review lifecycle (approve → SUCCESS, dismiss → FAILED + feedback recording), the report creation flow, drill-down execution creation, and the lateral join query semantics. |

---

### 3. `DeltaMiningExecutor.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningExecutor.java` |
| **Lines** | 297 |
| **Current comments** | **None** |
| **Role** | ES delta mining execution engine. Two core operations: (a) `executeDeltaMine()` — time-range-based incremental scan using Point-in-Time + search_after for all 19 `sec-*` index patterns; (b) `executeEntityMine()` — entity-specific deep-dive scan across all indices with deduplication. Includes circuit breaker (resilience4j), thread pool (4-8 threads), and dismissed-entity filtering. |
| **Key methods** | `executeDeltaMine()`, `executeEntityMine()`, `scanEntityIndex()`, `filterDismissedEntities()`, inner class `EntityFilter` |
| **Recommendation** | **High priority.** Add Chinese comments for: the PIT + search_after scroll pattern, the 19-index list semantics, circuit breaker config rationale (50% failure rate, 20-window sliding), the delta cursor tracking flow, entity scan strategy (src_ip / hostname / user_name matching), and the deduplication fingerprint mechanism. |

---

### 4. `TaskState.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskState.java` |
| **Lines** | 25 |
| **Current comments** | **None** |
| **Role** | Finite state machine for task execution lifecycle. 9 states (PENDING → QUEUED → RUNNING → DRILL_DOWN → AI_PENDING → PENDING_MANUAL_REVIEW → SUCCESS/FAILED/CANCELLED) with explicit transition map. |
| **Recommendation** | **High priority.** Add Chinese comments documenting each state's meaning, the valid transition matrix, and the overall state lifecycle flow. This is critical for anyone understanding the task pipeline. |

---

### 5. `TaskTimeoutWatcher.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskTimeoutWatcher.java` |
| **Lines** | 60 |
| **Current comments** | **None** |
| **Role** | Scheduled task timeout checker. Runs every 5 minutes via `@PostConstruct` scheduler. Kills RUNNING tasks after 2 hours, AI_PENDING tasks after 30 minutes. Graceful shutdown. |
| **Recommendation** | **High priority.** Add Chinese comments for timeout rationale, scheduler config, and shutdown handling. |

---

### 6. `AgentBundleService.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/evidence/AgentBundleService.java` |
| **Lines** | 286 |
| **Current comments** | English Javadoc on class + 3 helper methods |
| **Role** | Post-mining bundle processor. Orchestrates: read bundles from HDFS → merge → AI analysis → report save → status update. Called by `CallbackController` after Airflow DAG completion. |
| **Key methods** | `processBundles()`, `prepareMergedInput()`, `resolvePrimaryIndexType()`, `extractThreatLevel()`, `updateExecutionStatus()`, `createFallbackReport()` |
| **Recommendation** | **High priority.** Already has English Javadoc on class + some methods, but key logic (`processBundles`, `prepareMergedInput`, `updateExecutionStatus`) still needs Chinese comments. The merged input preparation (cross-index bundling, deduplication, event limiting at 200) is non-trivial. |

---

### 7. `PythonAgentClient.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/agent/PythonAgentClient.java` |
| **Lines** | 123 |
| **Current comments** | **None** (2 inline English comments only) |
| **Role** | Invokes the Python AI agent as a subprocess. Handles: evidence file reading (gzip + plain), JSON input construction, Python process execution, stdout parsing, fallback to mock analysis. |
| **Recommendation** | **High priority.** Add Chinese comments for: the subprocess invocation pattern, gzip/plain auto-detection, event sampling logic (max 50), fallback decision tree, and script resolution order. |

---

### 8. `CallbackController.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/CallbackController.java` |
| **Lines** | 179 |
| **Current comments** | English Javadoc on class + 5 methods |
| **Role** | Airflow DAG completion callback receiver. HMAC-SHA256 signature validation → status-based routing (`mining_done` / `mining_failed`) → triggers `AgentBundleService.processBundles()`. |
| **Key methods** | `handleCallback()`, `isValidSignature()`, `extractExecutionId()` |
| **Recommendation** | **High priority.** Critical security boundary. Add Chinese comments for HMAC validation logic, callback routing, error handling. |

---

### 9. `EvidenceFieldFilter.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/evidence/EvidenceFieldFilter.java` |
| **Lines** | 75 |
| **Current comments** | **None** |
| **Role** | Field-level filtering and deduplication for evidence records. Defines 14 `CORE_FIELDS` whitelist, SHA-256 based content dedup (max 100k entries), LRU eviction. |
| **Recommendation** | **High priority.** Add Chinese comments describing the field whitelist rationale, dedup mechanism (SHA-256 over raw_log/message), and memory-bound LRU cache implementation. |

---

### 10. `EvidenceBundleCompressor.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/evidence/EvidenceBundleCompressor.java` |
| **Lines** | 67 |
| **Current comments** | **None** |
| **Role** | Compresses evidence records into gzipped JSON Lines files. Output path: `{outputDir}/evidence_{taskId}_{indexType}_{date}.jsonl.gz`. Includes compression ratio estimation. |
| **Recommendation** | **High priority.** Add Chinese comments for the file naming convention, compression pipeline, and estimation logic. |

---

## TIER 2 — Pipeline & Infrastructure Logic

### 11. `AirflowClient.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/pipeline/AirflowClient.java` |
| **Lines** | 145 |
| **Current comments** | English Javadoc on class + 4 methods |
| **Role** | REST client for Airflow API v1. Trigger DAG runs, poll status, list task instances. Basic auth. |
| **Recommendation** | Medium priority. English Javadoc already present. Add Chinese comments for the API call patterns, error handling strategy, and auth mechanism. |

---

### 12. `TaskController.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/TaskController.java` |
| **Lines** | 118 |
| **Current comments** | **None** |
| **Role** | REST API endpoints for task CRUD + start/review/cancel operations. 7 endpoints under `/api/v1/tasks/`. |
| **Recommendation** | Medium priority. Add Chinese comments describing each endpoint's purpose, params, and response semantics. |

---

### 13. `SparkJobKiller.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/SparkJobKiller.java` |
| **Lines** | 44 |
| **Current comments** | **None** |
| **Role** | Kills Spark/YARN applications via RM REST API (`/ws/v1/cluster/apps/{appId}/state`). Called by `TaskOrchestrator.cancelTask()`. |
| **Recommendation** | Medium priority. Add Chinese comments for YARN kill API semantics. |

---

### 14. `HdfsBundleReader.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/evidence/HdfsBundleReader.java` |
| **Lines** | 108 |
| **Current comments** | English Javadoc on class + 2 methods |
| **Role** | Reads AgentBundle JSON files from HDFS (or local dev filesystem). Walks `{basePath}/{taskId}/` recursively, handles both single-object and JSON array bundle files. |
| **Recommendation** | Medium priority. Add Chinese comments for the directory walk strategy and multi-format bundle parsing. |

---

### 15. `ReportController.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/ReportController.java` |
| **Lines** | 40 |
| **Current comments** | **None** |
| **Role** | REST API for report retrieval. 2 endpoints under `/api/v1/reports/`: get by ID, list by task ID. |
| **Recommendation** | Medium priority. Add Chinese comments for API semantics. |

---

### 16. `IdempotencyInterceptor.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/config/IdempotencyInterceptor.java` |
| **Lines** | 60 |
| **Current comments** | **None** |
| **Role** | HTTP interceptor implementing idempotency via `Idempotency-Key` header. SELECT FOR UPDATE locking → placeholder insert → later update with real task_config_id. Handles key validation (max 255 chars), POST-only enforcement, and duplicate response. |
| **Recommendation** | Medium priority. Add Chinese comments explaining the idempotency protocol, locking strategy, and placeholder pattern. |

---

### 17. `DeltaMiningTracker.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningTracker.java` |
| **Lines** | 30 |
| **Current comments** | **None** |
| **Role** | Thin wrapper over `DeltaMiningRepository` to get/record delta cursors. |
| **Recommendation** | Medium priority. Add brief Chinese comments. |

---

### 18. `DeltaMiningRepository.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningRepository.java` |
| **Lines** | 41 |
| **Current comments** | **None** |
| **Role** | JDBC repository for delta mining persistence: cursor retrieval, cursor update, dismissed entity query. |
| **Recommendation** | Medium priority. Add Chinese comments for SQL semantics. |

---

### 19. `EsIndexManager.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/EsIndexManager.java` |
| **Lines** | 67 |
| **Current comments** | **None** |
| **Role** | ES index lifecycle management: apply index templates, apply ILM policies, bootstrap alias indices (with rollover alias), trigger rollover (50GB/1d). |
| **Recommendation** | Medium priority. Add Chinese comments for the ILM rollover lifecycle, template application, and alias strategy. |

---

### 20. `AsyncConfig.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/config/AsyncConfig.java` |
| **Lines** | 25 |
| **Current comments** | **None** |
| **Role** | Spring async thread pool config: 4 core / 8 max / 100 queue / CallerRunsPolicy. |
| **Recommendation** | Low priority. Brief Chinese comments. |

---

### 21. `WebConfig.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/config/WebConfig.java` |
| **Lines** | 19 |
| **Current comments** | **None** |
| **Role** | Registers `IdempotencyInterceptor` for `/api/v1/tasks/**`. |
| **Recommendation** | Low priority. Brief Chinese comments. |

---

### 22. `AppConfig.java`
| Attribute | Value |
|---|---|
| **Full path** | `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/config/AppConfig.java` |
| **Lines** | 18 |
| **Current comments** | **None** |
| **Role** | Spring `RestTemplate` bean with 10s connect / 30s read timeouts. |
| **Recommendation** | Low priority. Brief Chinese comments. |

---

## TIER 3 — Entity & DTO Classes (Template-heavy, lower priority)

These are primarily JPA entities, DTOs, and value objects with getters/setters. Comments add less value here.

### 23. `TaskExecutionEntity.java` — 92 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/entity/TaskExecutionEntity.java`
- **Role**: JPA entity for `task_execution` table. 15+ columns including JSONB fields (es_query_params, resource_usage), enum status, timestamps.
- **Comments**: None
- **Priority**: Low. Add Chinese comments for non-obvious fields (es_delta_cursor, es_query_params, mining_depth, index_type).

### 24. `TaskConfigEntity.java` — 66 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/entity/TaskConfigEntity.java`
- **Role**: JPA entity for `task_config` table. Task name, type, params (JSONB), cron expression, enabled flag.
- **Comments**: None
- **Priority**: Low.

### 25. `AnalysisReportEntity.java` — 64 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/entity/AnalysisReportEntity.java`
- **Role**: JPA entity for `analysis_report` table.
- **Comments**: None
- **Priority**: Low.

### 26. `AnalysisFeedbackEntity.java` — 56 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/entity/AnalysisFeedbackEntity.java`
- **Role**: JPA entity for `analysis_feedback` table. Records dismissed entities.
- **Comments**: None
- **Priority**: Low.

### 27. `TaskIdempotencyEntity.java` — 31 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/entity/TaskIdempotencyEntity.java`
- **Role**: JPA entity for `task_idempotency` table.
- **Comments**: None
- **Priority**: Low.

### 28. `AgentBundle.java` — 166 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/evidence/AgentBundle.java`
- **Role**: DTO matching the bundle schema. Contains nested DTOs: Entity, Statistics, TimelineEvent.
- **Comments**: English Javadoc on class + "Nested DTOs" section header.
- **Priority**: Low (already has English Javadoc).

### 29. `SecEventDocument.java` — 43 lines
- **Path**: `bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/entity/SecEventDocument.java`
- **Role**: Spring Data ES document mapping (`sec-*` index pattern).
- **Comments**: None
- **Priority**: Low.

### 30. `TaskVO.java` — 56 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/dto/TaskVO.java`
- **Role**: View object for task listing responses.
- **Comments**: None
- **Priority**: Low.

### 31. `TaskExecutionVO.java` — 39 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/dto/TaskExecutionVO.java`
- **Role**: View object for execution listing.
- **Comments**: None
- **Priority**: Low.

### 32. `CreateTaskRequest.java` — 30 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/dto/CreateTaskRequest.java`
- **Role**: Request DTO with validation annotations.
- **Comments**: None
- **Priority**: Low.

### 33. `DagRunResponse.java` — 59 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/pipeline/DagRunResponse.java`
- **Role**: DTO for Airflow API /dagRuns response.
- **Comments**: English Javadoc on class.
- **Priority**: Low.

### 34. `DagRunState.java` — 21 lines
- **Path**: `bigdata-sec-service/src/main/java/com/bigdata/sec/service/pipeline/DagRunState.java`
- **Role**: Enum mapping Airflow DAG run states (QUEUED, RUNNING, SUCCESS, FAILED).
- **Comments**: English Javadoc on class.
- **Priority**: Low.

---

## TIER 4 — JPA Repository Interfaces (Minimal Logic)

### 35-39. JPA Repositories (5 files)
| File | Lines | Priority |
|---|---|---|
| `TaskExecutionJpaRepository.java` | 70 | Low |
| `TaskConfigJpaRepository.java` | 32 | Low |
| `AnalysisReportJpaRepository.java` | 25 | Low |
| `AnalysisFeedbackJpaRepository.java` | 16 | Low |
| `IdempotencyJpaRepository.java` | 19 | Low |
| `AnalysisReportRepository.java` (JDBC-based) | 23 | Low |
| `IdempotencyRepository.java` (JDBC-based) | 35 | Low |

- All under `bigdata-sec-service/src/main/java/com/bigdata/sec/service/repository/jpa/` or `config/repository/`
- Standard Spring Data JPA interfaces with native queries for custom SQL.
- **Recommendation**: Low priority. Add Chinese comments only for non-obvious native queries (e.g., the LATERAL JOIN in TaskConfigJpaRepository, the failRunningExpired/failAiPendingExpired timeouts in TaskExecutionJpaRepository).

---

### 40. `SecApplication.java` — 17 lines
- **Path**: `bigdata-sec-api/src/main/java/com/bigdata/sec/api/SecApplication.java`
- **Role**: Spring Boot main entry point.
- **Comments**: None
- **Priority**: Low.

---

## Test Files (for reference, not for comments)

| File | Lines |
|---|---|
| `TaskStateMachineTest.java` | 34 |
| `DeltaMiningExecutorTest.java` | 27 |
| `EsIndexManagerTest.java` | 79 |
| `EvidenceBundleCompressorTest.java` | 57 |

---

## Caveats / Not Found

- No files currently have any Chinese comments.
- Only 5 files have English Javadoc comments: `AgentBundle`, `AgentBundleService`, `AirflowClient`, `CallbackController`, `HdfsBundleReader`, `DagRunResponse`, `DagRunState`.
- The project has **no existing comment convention** or style guide visible in the codebase.
- Some files mix concerns (e.g., `TaskConfigService` contains both CRUD and business logic — commenting will help clarify the responsibilities).
- The `DeltaMiningExecutor` is the largest single file (297 lines) and has the most complex logic without any comments at all.
