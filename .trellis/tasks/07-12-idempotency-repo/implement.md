## Implementation Checklist

1. 创建 `IdempotencyRepository.java`
   - `findTaskConfigIdWithLock(String key) → Long`
   - `upsert(String key)`
   - `updateTaskConfigId(String key, Long taskConfigId)`
2. 修改 `IdempotencyInterceptor.java`：注入 Repository，移除 JdbcTemplate
3. 修改 `TaskController.java`：注入 Repository，移除 JdbcTemplate
4. 编译验证

## Validation

```bash
cd bigdata-sec-core && mvn compile -pl bigdata-sec-api -am
```
