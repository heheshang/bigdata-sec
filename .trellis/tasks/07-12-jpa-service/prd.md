# PRD: JPA 实体 + Repository + Service 迁移

## Goal

将 5 个自定义 JdbcTemplate Repository 替换为 Spring Data JPA Entity + JpaRepository，迁移 Service 层调用。

## Files

### Create
- 5 `@Entity` classes
- 5 `JpaRepository` interfaces

### Modify
- `bigdata-sec-service/pom.xml` — add `spring-boot-starter-data-jpa`
- `TaskConfigService.java` — inject JPA repos
- `TaskOrchestrator.java` — inject JPA repos
- `TaskTimeoutWatcher.java` — inject JPA repos
- `IdempotencyInterceptor.java` — inject JPA repos
- `TaskController.java` — inject JPA repos

### Keep (native SQL — cannot JPA)
- `AnalysisReportRepository.java` — jsonb_set native query
- `IdempotencyRepository.java` — ON CONFLICT native query

## Acceptance Criteria

- [ ] 5 @Entity + 5 JpaRepository 创建完成
- [ ] Service 层无 JdbcTemplate 注入（通过 JPA 或保留的 native repos）
- [ ] 编译通过
