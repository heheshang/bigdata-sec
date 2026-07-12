# PRD: JPA + Spring Data ES 迁移

## Goal

将数据访问层从 JdbcTemplate 迁移到 Spring Data JPA，并评估/迁移 Elasticsearch 访问到 Spring Data Elasticsearch。

## Background

- `spring-boot-starter-data-jpa` 已在 `bigdata-sec-api/pom.xml` 声明但从未使用
- 6 个自定义 `@Repository` 类（IdempotencyRepository、TaskConfigRepository、TaskExecutionRepository、AnalysisReportRepository、AnalysisFeedbackRepository、DeltaMiningRepository）全部使用 `JdbcTemplate`
- ES 访问使用原生 `co.elastic.clients.elasticsearch.ElasticsearchClient`，无 Spring Data ES
- PostgreSQL 特有功能：JSONB、自定义枚举（task_status）、RETURNING id、jsonb_set、type cast

## Scope

### JPA 迁移

1. 为 5 张业务表创建 `@Entity` 类（task_config, task_execution, analysis_report, analysis_feedback, task_idempotency）
2. 创建 `JpaRepository` 接口替换当前 5 个自定义 `@Repository`（DeltaMiningRepository 保持不动）
3. PostgreSQL 兼容：
   - JSONB 列 → `@JdbcTypeCode(SqlTypes.JSON)` (Hibernate 6.x)
   - `task_status` 枚举 → Hibernate 自定义类型
   - `FOR UPDATE` → `@Lock(PESSIMISTIC_WRITE)`
   - `ON CONFLICT` / `jsonb_set` → 保留 `@Query(nativeQuery = true)` 或 JdbcTemplate 降级
4. Spring Data `@Lock` / `@Modifying` / `@Query` 替换手写 SQL

### ES 迁移

1. 添加 `spring-boot-starter-data-elasticsearch` 依赖（Spring Boot 3.2.x 兼容）
2. 用自动配置替换手动 `EsClientConfig`
3. 创建 `@Document` 类定义索引 document 结构
4. 复杂查询（PIT + search_after）保留原生 `ElasticsearchClient`

## Out of Scope

- 数据库 Schema 变更（Flyway 迁移不变）
- 业务逻辑变更
- audit_log 表（当前无业务使用）
- DeltaMiningRepository 保持 JdbcTemplate（common 模块无 JPA）

## Acceptance Criteria

- [ ] 5 张表的 `@Entity` + `JpaRepository` 创建完成
- [ ] TaskConfigService/TaskOrchestrator/TaskTimeoutWatcher 等改用 JpaRepository
- [ ] `spring-boot-starter-data-elasticsearch` 引入，EsClientConfig 改用自动配置
- [ ] 全量编译通过
- [ ] PostgreSQL 特有操作（JSONB、枚举、jsonb_set）正确处理
