# Incr4 — 纵深挖掘 技术设计

## 改动范围

只改一个文件：`TaskOrchestrator.java`，三个方法。

### 1. `triggerDrillDown()` — 读取时间参数

**当前**（`:152-191`）：
```java
List<Map<String, Object>> drillEvents = miningExecutor.executeEntityMine(
    childExecutionId, entities, null, null);  // ALL TIME
```

**改为**：
```java
String[] expandedWindow = computeExpandedWindow(config);
List<Map<String, Object>> drillEvents = miningExecutor.executeEntityMine(
    childExecutionId, entities, expandedWindow[0], expandedWindow[1]);
```

### 2. 新增 `computeExpandedWindow(config)` — 解析 + 扩展

```java
private String[] computeExpandedWindow(Map<String, Object> config) {
    try {
        Object paramsObj = config.get("params");
        if (paramsObj == null) {
            log.warn("No params found in task_config, drill-down without time filter");
            return new String[]{null, null};
        }

        // Handle PGobject JSONB → String
        String paramsJson = paramsObj instanceof PGobject
            ? ((PGobject) paramsObj).getValue()
            : paramsObj.toString();
        
        @SuppressWarnings("unchecked")
        Map<String, Object> params = MAPPER.readValue(paramsJson, Map.class);

        String windowStart = (String) params.get("window_start");
        String windowEnd = (String) params.get("window_end");

        if (windowStart == null || windowEnd == null) {
            log.warn("Missing window_start/window_end in params, drill-down without time filter");
            return new String[]{null, null};
        }

        // Expand: start - 7 days, end + 1 day
        Instant start = Instant.parse(windowStart).minus(7, ChronoUnit.DAYS);
        Instant end = Instant.parse(windowEnd).plus(1, ChronoUnit.DAYS);

        return new String[]{start.toString(), end.toString()};
    } catch (Exception e) {
        log.error("Failed to compute expanded window, drill-down without time filter: {}", e.getMessage());
        return new String[]{null, null};
    }
}
```

### 3. 新增 import

```java
import org.postgresql.util.PGobject;
import java.time.temporal.ChronoUnit;
```

### 数据流

```
task_config.params JSONB
  ├── "window_start": "2026-07-10T00:00:00Z"
  └── "window_end":   "2026-07-10T01:00:00Z"
         │
         ▼
computeExpandedWindow()
  ├── start - 7d  → "2026-07-03T00:00:00Z"
  └── end   + 1d  → "2026-07-11T01:00:00Z"
         │
         ▼
executeEntityMine(entities, expandedStart, expandedEnd)
         │
         ▼
scanEntityIndex() ES query:
  bool.must.range(@timestamp)
    .gte("2026-07-03T00:00:00Z")
    .lte("2026-07-11T01:00:00Z")
```

### 回滚

- 恢复 `executeEntityMine()` 调用为 `null, null`
- 移除 `computeExpandedWindow()` 方法
