# Implementation: JPA + ES Migration Plan

## Child Tasks

| Child | Title | Scope | Deps |
|-------|-------|-------|------|
| A | JPA 实体 + Repository + Service 迁移 | 5 @Entity, 5 JpaRepository, 替换 TaskConfigService/TaskOrchestrator/TaskTimeoutWatcher 中的调用 | 无 |
| B | ES Spring Data + 自动配置 | 添加依赖, 替换 EsClientConfig, @Document 类 | 无 |

## Implementation Order

### Child A: JPA Migration

1. ADD `spring-boot-starter-data-jpa` to `bigdata-sec-service/pom.xml`
2. Create `@Entity` classes (5 files): TaskConfigEntity, TaskExecutionEntity, AnalysisReportEntity, AnalysisFeedbackEntity, TaskIdempotencyEntity
3. Create `JpaRepository` interfaces (5 files): TaskConfigJpaRepository, TaskExecutionJpaRepository, AnalysisReportJpaRepository, AnalysisFeedbackJpaRepository, IdempotencyJpaRepository
4. Keep native-SQL repos for: jsonb_set, ON CONFLICT
5. Migrate TaskConfigService: inject JPA repos + keep native repos for special methods
6. Migrate TaskOrchestrator: TaskExecutionJpaRepository + TaskConfigJpaRepository
7. Migrate TaskTimeoutWatcher: TaskExecutionJpaRepository
8. Review IdempotencyInterceptor + TaskController: convert to JPA if possible
9. Compile & verify

### Child B: ES Migration

1. ADD `spring-boot-starter-data-elasticsearch` to `bigdata-sec-common/pom.xml`
2. Configure `spring.elasticsearch.*` properties (document format)
3. REMOVE `EsClientConfig.java` (manual RestClient/Transport setup)
4. Create `@Document` class: `SecEventDocument`
5. Update DeltaMiningExecutor to use auto-configured `ElasticsearchClient`
6. Compile & verify

## Validation

```bash
cd bigdata-sec-core && mvn compile
```

## Risk Points

- PostgreSQL JSONB enum mapping may need Hibernate 6 custom dialect
- `ON CONFLICT DO NOTHING` cannot be expressed in standard JPA — keep native query
- `jsonb_set()` is PostgreSQL-specific — must use native query
- ES auto-configuration may conflict with existing manual RestClient setup
- Spring Data Elasticsearch 5.2.x + Spring Boot 3.2.0 compatibility (check before upgrading)
