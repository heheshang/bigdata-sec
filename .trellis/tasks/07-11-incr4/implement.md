# Incr4 — 纵深挖掘 实施计划

## 实施顺序

单文件单修改，顺序执行。

---

### Step 1: TaskOrchestrator.java — 新增 computeExpandedWindow

**文件:**
- `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskOrchestrator.java`

**改动:**
1. 新增 imports:
   ```java
   import org.postgresql.util.PGobject;
   import java.time.temporal.ChronoUnit;
   ```

2. 新增 `computeExpandedWindow(Map<String, Object> config)` 方法：
   - 从 `config.get("params")` 解析 JSONB
   - 提取 `window_start` / `window_end`
   - 返回 `[start - 7d, end + 1d]`
   - 异常/缺字段时 log warning + 返回 `[null, null]`

3. 修改 `triggerDrillDown()` 行 173-174：
   ```java
   // OLD:
   List<Map<String, Object>> drillEvents = miningExecutor.executeEntityMine(
       childExecutionId, entities, null, null);
   
   // NEW:
   String[] expanded = computeExpandedWindow(config);
   List<Map<String, Object>> drillEvents = miningExecutor.executeEntityMine(
       childExecutionId, entities, expanded[0], expanded[1]);
   ```

**验证:**
```bash
cd bigdata-sec-core && mvn compile -q 2>&1 | tail -10
```

### Step 2: 回归测试

```bash
cd bigdata-sec-python && python -m pytest tests/ -v -k "not spark and not docker" 2>&1 | tail -5
cd bigdata-sec-core && mvn compile -q 2>&1 | tail -10
```

---

## Rollback

- 恢复三个改动点：import、新方法、行 173-174 调用
