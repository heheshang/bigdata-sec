# Incr5 — 分析师反馈回路 技术设计

## 架构

```
Analyst
  │ POST /api/v1/tasks/{id}/review?action=approve
  │                              ?action=dismiss&reason=误报
  ▼
TaskController.reviewTask()
  │
  ├─ approve → TaskConfigService.updateStatus(id, SUCCESS)
  │
  └─ dismiss → TaskConfigService.dismissEntities(executionId, reason)
       │
       ├─ 1. 读 analysis_report.raw_result->'high_risk_entities'
       ├─ 2. INSERT INTO analysis_feedback (entity_type, entity_value, action, reason, ...)
       └─ 3. UPDATE task_execution SET status = FAILED

后续执行:
  DeltaMiningExecutor.executeEntityMine()
    │
    ├─ 1. Query analysis_feedback WHERE action='dismiss' → Set<String> dismissedEntities
    └─ 2. Filter input entities: skip if entity.value in dismissedEntities
         → 只挖掘未被误报标记的实体
```

## 数据模型

### V8__analysis_feedback.sql

```sql
CREATE TABLE analysis_feedback (
    id                BIGSERIAL PRIMARY KEY,
    task_execution_id BIGINT       NOT NULL REFERENCES task_execution(id),
    entity_type       VARCHAR(16)  NOT NULL,   -- 'ip', 'hostname', 'user'
    entity_value      VARCHAR(256) NOT NULL,   -- 误报实体的值
    action            VARCHAR(16)  NOT NULL,   -- 'dismiss' (当前仅此值)
    reason            TEXT,
    dismissed_by      VARCHAR(64)  NOT NULL DEFAULT 'analyst',
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_feedback_entity ON analysis_feedback(entity_value);
CREATE INDEX idx_feedback_exec ON analysis_feedback(task_execution_id);
```

## 改动文件

### 1. V8__analysis_feedback.sql（新建）

### 2. TaskController.java — 新增 reviewTask 端点

```
POST /api/v1/tasks/{id}/review?action=approve|dismiss&reason=...
```

验证逻辑：
- `id` 对应的 `task_execution` 必须是 `PENDING_MANUAL_REVIEW` 状态
- `action` 必须为 `approve` 或 `dismiss`

### 3. TaskConfigService.java — 新增 review 方法

```java
@Transactional
public void reviewExecution(Long executionId, String action, String reason, String dismissedBy) {
    if ("approve".equals(action)) {
        updateStatus(executionId, "SUCCESS");
    } else if ("dismiss".equals(action)) {
        // 1. Read high_risk_entities from report
        List<Map<String, Object>> entities = fetchHighRiskEntities(executionId);
        // 2. Insert feedback for each entity
        for (var entity : entities) {
            jdbc.update("INSERT INTO analysis_feedback (...) VALUES (?, ?, ?, ?, ?, ?)",
                executionId, entity.get("type"), entity.get("value"),
                "dismiss", reason, dismissedBy);
        }
        // 3. Update execution status
        updateStatus(executionId, "FAILED");
    }
}
```

### 4. DeltaMiningExecutor.java — 实体过滤

在 `executeEntityMine()` 开头添加：

```java
// Load dismissed entities
Set<String> dismissed = loadDismissedEntities();
// Filter input
List<EntityFilter> activeEntities = entities.stream()
    .filter(e -> !dismissed.contains(e.getValue()))
    .collect(Collectors.toList());
if (activeEntities.isEmpty()) return List.of();
```

`loadDismissedEntities()` 可以通过构造函数注入 `JdbcTemplate` 实现（已在类中通过 DeltaMiningTracker 间接使用）。

## 边界情况

| 场景 | 处理 |
|------|------|
| 任务不是 PENDING_MANUAL_REVIEW | 400: "Task not in reviewable state" |
| report 没有 high_risk_entities | 仅转 FAILED，不写 feedback |
| 实体已被 dismiss（重复操作） | 幂等：INSERT 不冲突 |
| action 无效 | 400: "Invalid action" |

## Rollback

- Drop `analysis_feedback` 表（V8 migration 回退）
- 移除 `TaskController.reviewTask()` 端点
- 恢复 `DeltaMiningExecutor` 实体过滤逻辑
