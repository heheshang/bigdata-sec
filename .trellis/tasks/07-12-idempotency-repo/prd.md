# PRD: IdempotencyRepository + TaskController/Interceptor 重构

## Goal

将 IdempotencyInterceptor（2处SQL）和 TaskController（1处SQL）中的直接 JDBC 操作抽取到 `IdempotencyRepository`。

## Files

- `TaskController.java` (bigdata-sec-api)
- `IdempotencyInterceptor.java` (bigdata-sec-api)

## Acceptance Criteria

- [ ] `IdempotencyRepository` 创建在 `com.bigdata.sec.api.config.repository` 包下
- [ ] TaskController 的 `JdbcTemplate` 字段移除，改为注入 `IdempotencyRepository`
- [ ] IdempotencyInterceptor 的 `JdbcTemplate` 字段移除，改为注入 `IdempotencyRepository`
- [ ] 编译通过，业务逻辑不变
