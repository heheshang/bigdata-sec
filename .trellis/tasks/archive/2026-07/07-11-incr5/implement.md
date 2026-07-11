# Incr5 — 分析师反馈回路 实施计划

## 实施顺序

migration → Java 三层（Service → Controller → Executor）

---

### Step 1: V8__analysis_feedback.sql

**文件:** `bigdata-sec-core/bigdata-sec-dal/src/main/resources/db/migration/V8__analysis_feedback.sql`

**验证:**
```bash
# SQL 语法检查（无实际执行）
```

### Step 2: TaskConfigService.java — reviewExecution 方法

**文件:**
- `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskConfigService.java`

**新增方法:**
- `reviewExecution(Long executionId, String action, String reason, String dismissedBy)`:
  - 校验 `action ∈ {approve, dismiss}`
  - approve → `UPDATE task_execution SET status = 'SUCCESS' ...`
  - dismiss → 读 `analysis_report.raw_result->'high_risk_entities'` → INSERT feedback → UPDATE status = 'FAILED'
- `fetchHighRiskEntities(Long executionId)`: 查 `raw_result->'high_risk_entities'` JSONB 并反序列化
- `updateStatus(Long executionId, String status)`: 状态更新 SQL

**验证:**
```bash
cd bigdata-sec-core && mvn compile -q 2>&1 | grep -v "^WARNING"
```

### Step 3: TaskController.java — reviewTask 端点

**文件:**
- `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/TaskController.java`

**新增端点:**
```java
@PostMapping("/{id}/review")
public ResponseEntity<?> reviewTask(
    @PathVariable Long id,
    @RequestParam String action,       // "approve" | "dismiss"
    @RequestParam(required = false) String reason,
    @RequestParam(required = false) String dismissedBy
) {
    // 1. 查询 execution
    // 2. 校验 status == PENDING_MANUAL_REVIEW
    // 3. 校验 action valid
    // 4. 调用 taskConfigService.reviewExecution()
    // 5. 返回 200
}
```

**验证:**
```bash
cd bigdata-sec-core && mvn compile -q 2>&1 | grep -v "^WARNING"
```

### Step 4: DeltaMiningExecutor.java — 实体过滤

**文件:**
- `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningExecutor.java`

**改动:**
在 `executeEntityMine()` 开头添加 dismissed entities 过滤逻辑：
1. Query `analysis_feedback WHERE action='dismiss'` → collect `entity_value` set
2. Filter input entities: skip if `e.getValue()` in dismissed set

需要注入 `JdbcTemplate`（或通过 `DeltaMiningTracker` 代理）。

**验证:**
```bash
cd bigdata-sec-core && mvn compile -q 2>&1 | grep -v "^WARNING"
```

### Step 5: 回归测试

```bash
cd bigdata-sec-python && python -m pytest tests/ -v -k "not spark and not docker" 2>&1 | tail -5
cd bigdata-sec-core && mvn compile -q 2>&1 | grep -c "^\[ERROR\]" || echo "Java compile OK"
```

---

## Rollback

- Step 1: `DROP TABLE analysis_feedback; DELETE FROM flyway_schema_history WHERE version = '8';`
- Step 2-3: 移除 review 方法 + 端点
- Step 4: 移除实体过滤逻辑
