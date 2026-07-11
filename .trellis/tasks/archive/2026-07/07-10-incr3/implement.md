# Incr3 — BF UDF 优化 + 报告二次下钻 实施计划

## 实施顺序

S1（BF UDF 优化）→ S2（报告二次下钻）

---

## S1: BF UDF 性能优化 + Benchmark 对比

### S1-1: mining_historical_diff.py — 改为 rdd.mapPartitions

**文件:**
- `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py`

**改动范围:**
替换 Step 4（行 272-284）的 UDF 实现。

```python
# --- OLD ---
def bf_filter_udf(fingerprint: Optional[str]) -> bool:
    if fingerprint is None:
        return True
    bf = broadcast_bf.value
    return fingerprint not in bf

bf_filter = F.udf(bf_filter_udf, "boolean")
df_candidates = df_current.filter(bf_filter(F.col("_fingerprint")))

# --- NEW ---
def bf_filter_partition(rows):
    bf = broadcast_bf.value
    for row in rows:
        fp = row["_fingerprint"]
        if fp is None or fp not in bf:
            yield row

df_candidates = df_current.rdd.mapPartitions(bf_filter_partition).toDF(df_current.schema)
```

移除 `from typing import List, Optional` 中的 `Optional`（不再使用）— 检查实际使用情况。

**验证:**
```bash
cd bigdata-sec-python && python -m pytest tests/ -v -k "not spark and not docker" 2>&1 | tail -10
cd bigdata-sec-python && python -m flake8 bigdata_sec/mining/scripts/mining_historical_diff.py --max-line-length=120
```

### S1-2: benchmark_bloom_filter.py — 添加 mode 对比参数

**文件:**
- `bigdata-sec-python/benchmark/benchmark_bloom_filter.py`

**改动:**
1. 新增 `--mode` CLI 参数（choices: `direct`, `batch`, `both`；默认 `both`）
2. `run_single` 新增 `mode` 参数：
   - `direct`：当前实现，逐一 add + 逐一 in
   - `batch`：批量 add + for 循环 in（模拟 mapPartitions 内部行为）
3. 输出列新增 `mode`

**验证:**
```bash
cd bigdata-sec-python && python benchmark/benchmark_bloom_filter.py --sizes 1000,10000 --error-rates 0.01 --mode both 2>&1
# 验证输出包含 direct / batch 两行对比
```

### S1-3: 回归测试

```bash
cd bigdata-sec-python && python -m pytest tests/ -v -k "not spark and not docker" 2>&1 | tail -5
cd bigdata-sec-python && python -m flake8 bigdata_sec/mining/scripts/mining_historical_diff.py --max-line-length=120
cd bigdata-sec-python && python -m flake8 benchmark/benchmark_bloom_filter.py --max-line-length=120
```

---

## S2: 报告二次下钻

### Implementation Order: Python → Java (可独立验证)

---

### S2-1: DB Migration — mining_depth 字段

**文件:** `bigdata-sec-db/src/main/resources/db/migration/V6__add_mining_depth.sql`

```sql
ALTER TABLE task_execution ADD COLUMN mining_depth INTEGER DEFAULT 0;
```

---

### S2-2: Python — report_generator.py 添加 high_risk_entities

**文件:**
- `bigdata-sec-python/bigdata_sec/report/report_generator.py`

**改动:**
`generate()` 方法（~行 9-26）：在 report dict 中新增 `high_risk_entities` 字段。

```python
def _extract_high_risk_entities(self, cross_chain: list, top_n: int = 5) -> list:
    """Extract top N high-risk entities from cross-index evidence chain.
    
    Priority: entities appearing in 2+ indices, sorted by event_count desc.
    IP-typed entities are preferred.
    """
    eligible = [e for e in cross_chain if len(e.get("indices", [])) >= 1]
    # Sort: multi-index first, then by event_count
    eligible.sort(key=lambda e: (len(e.get("indices", [])) >= 2, e.get("event_count", 0)), reverse=True)
    return eligible[:top_n]
```

在 `generate()` 末尾调用并写入 `high_risk_entities`。

**验证:**
```bash
cd bigdata-sec-python && python -m pytest tests/test_report_generator.py -v 2>&1 | tail -10
```

### S2-3: Java — DeltaMiningExecutor 新增 executeEntityMine

**文件:**
- `bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningExecutor.java`

**新方法:**
```java
public List<Map<String, Object>> executeEntityMine(
    Long taskId,
    List<EntityFilter> entities,
    String timeStart,
    String timeEnd,
    List<String> allIndices
) {
    // For each entity, construct bool.should query matching src_ip, hostname, user_name
    // For each index, run PIT + search_after
    // Merge + deduplicate results
    // Return events for bundling
}
```

**EntityFilter DTO:**
```java
public class EntityFilter {
    private String type;   // "ip" | "hostname" | "user"
    private String value;
    private int eventCount;
    private List<String> indicesSeen;
}
```

### S2-4: Java — TaskOrchestrator 添加下钻触发器

**文件:**
- `bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskOrchestrator.java`

**改动:**
`executeTask()` 方法（~行 90-109），在 `createReport()` 调用后：

```java
// After report creation (~line 97)
int miningDepth = execution.getMiningDepth() != null ? execution.getMiningDepth() : 0;
if (miningDepth < MAX_DRILL_DOWN_DEPTH(1)) {
    List<EntityFilter> entities = extractEntitiesFromReport(report);
    if (!entities.isEmpty()) {
        Long childExecutionId = taskConfigService.createChildExecution(
            execution.getId(), config.getId(), miningDepth + 1, entities
        );
        List<Map<String, Object>> drillEvents = deltaMiningExecutor.executeEntityMine(
            childExecutionId, entities, timeStart, timeEnd, ALL_INDICES
        );
        // Bundle → LLM analyze → supplemental report
        Map<String, Object> drillReport = runDrillPipeline(childExecutionId, drillEvents);
        // Attach to parent report
        reportService.appendDrillDownReport(execution.getId(), drillReport);
    }
}
```

### S2-5: Java — 补充报告管道

**文件:**
- `bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskOrchestrator.java`
  (新增 `runDrillPipeline` 私有方法)

```java
private Map<String, Object> runDrillPipeline(Long execId, List<Map<String, Object>> events) {
    // 1. Compress events → JSON lines
    byte[] compressed = evidenceBundleCompressor.compressToJsonLines(events);
    // 2. Analyze via PythonAgentClient
    String analysisJson = pythonAgentClient.analyze(execId, compressed);
    // 3. Build report
    return reportGenerator.generateReport(execId, analysisJson);
}
```

### S2-6: Java — 报告合并 + 数据库持久化

在 `analysis_report.raw_result` JSONB 中追加 `drill_down_reports` 数组。

### S2-7: 测试

```bash
# Python 测试
cd bigdata-sec-python && python -m pytest tests/test_report_generator.py -v

# Java 编译
cd bigdata-sec-core && mvn compile -q

# 集成验证：模拟 E2E
# (需 ES + Spark 环境)
```

---

## S1 + S2 总体验证

```bash
# Python 全量测试
cd bigdata-sec-python && python -m pytest tests/ -v -k "not spark and not docker" 2>&1 | tail -5

# lint
cd bigdata-sec-python && flake8 bigdata_sec/mining/scripts/mining_historical_diff.py benchmark/benchmark_bloom_filter.py bigdata_sec/report/report_generator.py --max-line-length=120

# Java 编译
cd bigdata-sec-core && mvn compile -q

# Benchmark
cd bigdata-sec-python && python benchmark/benchmark_bloom_filter.py --sizes 1000,10000 --error-rates 0.01 --mode both 2>&1
```

---

## Elapsed Time Estimate

| Step | 文件 | 估时 |
|------|------|------|
| S1-1 | mining_historical_diff.py | 0.5h |
| S1-2 | benchmark_bloom_filter.py | 1h |
| S1-3 | 回归测试 | 0.2h |
| S2-1 | DB migration | 0.2h |
| S2-2 | report_generator.py | 0.5h |
| S2-3 | DeltaMiningExecutor | 1.5h |
| S2-4 | TaskOrchestrator | 1h |
| S2-5 | runDrillPipeline | 0.5h |
| S2-6 | 报告合并持久化 | 0.3h |
| S2-7 | 测试 | 0.5h |
| **Total** | | **6.2h** |

## Rollback

- **S1-1**: 恢复 UDF 代码
- **S1-2**: 恢复 benchmark 脚本
- **S2-1**: `ALTER TABLE task_execution DROP COLUMN mining_depth`
- **S2-2**: 恢复 report_generator.py
- **S2-3 ~ S2-6**: 回退对应 Java 文件
