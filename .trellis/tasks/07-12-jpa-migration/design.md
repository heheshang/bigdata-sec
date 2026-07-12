# Design: JPA + Spring Data ES 迁移

## Architecture

```
Before:                           After:
┌─────────────────────────┐       ┌──────────────────────────────┐
│ Service                  │       │ Service                      │
│  └→ @Repository(Jdbc)   │       │  └→ JpaRepository (Spring)   │
└─────────────────────────┘       │  └→ @Repository (native SQL) │
                                  └──────────────────────────────┘
```

## Module Dependency Changes

### bigdata-sec-service/pom.xml
- ADD: `spring-boot-starter-data-jpa` (entities + repos here)
- KEEP: `spring-boot-starter-jdbc` (for native-SQL fallbacks)

### bigdata-sec-common/pom.xml
- ADD: `spring-boot-starter-data-elasticsearch` 
- ADD: `spring-boot-starter-data-jpa` (not strictly needed; remove JdbcTemplate dep if unused)
- KEEP: `elasticsearch-java` (native client for complex ES queries)

### bigdata-sec-api/pom.xml
- KEEP: `spring-boot-starter-data-jpa` (already present)
- REMOVE: `spring-boot-starter-jdbc` (after confirming no direct JDBC usage)

## JPA Entity Design

### Table → Entity Mapping

| DB Table | Entity | JpaRepository | Notes |
|----------|--------|---------------|-------|
| `task_config` | `TaskConfigEntity` | `TaskConfigJpaRepository` | params: JSONB, 自动 ID |
| `task_execution` | `TaskExecutionEntity` | `TaskExecutionJpaRepository` | status: 枚举, es_delta_cursor: Instant |
| `analysis_report` | `AnalysisReportEntity` | `AnalysisReportJpaRepository` | raw_result: JSONB |
| `analysis_feedback` | `AnalysisFeedbackEntity` | `AnalysisFeedbackJpaRepository` | — |
| `task_idempotency` | `TaskIdempotencyEntity` | `IdempotencyJpaRepository` | idempotency_key: PK String |

### PostgreSQL Compatibility

| PostgreSQL 特性 | JPA 方案 |
|----------------|---------|
| `JSONB` | `@JdbcTypeCode(SqlTypes.JSON)` + `@Column(columnDefinition = "jsonb")` |
| `BIGSERIAL` (auto-id) | `@GeneratedValue(strategy = IDENTITY)` |
| `?::task_status` 枚举 | `@Enumerated(STRING)` + `@Column(columnDefinition = "task_status")` |
| `FOR UPDATE` | `@Lock(LockModeType.PESSIMISTIC_WRITE)` |
| `ON CONFLICT DO NOTHING` | `@Query(nativeQuery = true, ...)` |
| `jsonb_set()` | `@Query(nativeQuery = true, ...)` |
| `RETURNING id` | JPA `persist()` after flush |
| `TIMESTAMPTZ` | `Instant` 类型 + `@Column(columnDefinition = "timestamptz")` |

### Service-Layer Mapping

Old `TaskConfigService` + JdbcTemplate Repository → New Service:
```
TaskConfigService
├── taskConfigRepository (Jdbc) → TaskConfigJpaRepository (Spring Data)
├── taskExecutionRepository (Jdbc) → TaskExecutionJpaRepository
├── analysisReportRepository (Jdbc) → AnalysisReportJpaRepository
└── analysisFeedbackRepository (Jdbc) → AnalysisFeedbackJpaRepository
```

Methods needing native SQL (keep as `@Query(nativeQuery = true)`):
- `AnalysisReportRepository.appendDrillDownReport()` — jsonb_set
- `IdempotencyRepository.insertOnConflictDoNothing()` — ON CONFLICT
- `IdempotencyRepository.findTaskConfigIdWithLock()` — FOR UPDATE → `@Lock`
- `TaskExecutionRepository.updateStatusByConfigIdAndStatus()` — bulk status update
- `TaskExecutionRepository.failRunningExpired()` — batch timeout

## ES Migration

### Auto-Configuration Replacement

Manual `EsClientConfig.java`:
```java
@Bean ElasticsearchClient → REMOVE (auto-configured)
@Bean RestClient → REMOVE (auto-configured)
```

Spring Boot auto-configuration (application.yml):
```yaml
spring:
  elasticsearch:
    uris: http://localhost:9200
    username: ${ES_USERNAME:}
    password: ${ES_PASSWORD:}
```

### @Document Classes

```java
@Document(indexName = "sec-{type}-*", createIndex = false)
public class SecEventDocument {
    @Id private String id;
    @Field(type = FieldType.Date) private Instant timestamp;
    @Field(type = FieldType.Keyword) private String fingerprint;
    @Field(type = FieldType.Ip) private String srcIp;
    @Field(type = FieldType.Keyword) private String hostname;
    @Field(type = FieldType.Keyword) private String userName;
    // ... other common fields
}
```

### Complex Query Handling

`DeltaMiningExecutor` keeps using `ElasticsearchClient` (now auto-configured) for:
- PIT open/close
- search_after pagination
- Bool queries with should clauses

## Package Structure

```
bigdata-sec-service/src/main/java/com/bigdata/sec/service/
├── entity/
│   ├── TaskConfigEntity.java
│   ├── TaskExecutionEntity.java
│   ├── AnalysisReportEntity.java
│   ├── AnalysisFeedbackEntity.java
│   └── TaskIdempotencyEntity.java
└── repository/
    ├── jpa/
    │   ├── TaskConfigJpaRepository.java
    │   ├── TaskExecutionJpaRepository.java
    │   ├── AnalysisReportJpaRepository.java
    │   ├── AnalysisFeedbackJpaRepository.java
    │   └── IdempotencyJpaRepository.java
    └── sql/ (keep native-SQL repos)
        ├── AnalysisReportRepository.java (jsonb_set only)
        └── IdempotencyRepository.java (ON CONFLICT only)
```

## Rollback

- New JPA entities + repos don't affect existing JDBC repos (can coexist)
- EsClientConfig removal: if auto-config fails, restore manual config
- Switch in Service layer is the risky step — each method replaced one at a time
