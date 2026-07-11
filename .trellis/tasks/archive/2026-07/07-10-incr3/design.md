# Incr3 — BF UDF 优化 + 报告二次下钻 技术设计

---

## S1 — BF UDF 性能优化

### 当前瓶颈

```
// mining_historical_diff.py:275-282
bf_filter_udf(fingerprint) → F.udf(...) → df.filter(bf_filter(col))
```

`F.udf` 路径：DataFrame 列 → Arrow RecordBatch → Python 反序列化 → 逐行调用 → 序列化回 JVM。每行独立跨越 JVM↔Python 边界。

### Map Partitions 方案

```
bf_filter_partition(rows) → rdd.mapPartitions() → toDF()
```

`rdd.mapPartitions` 为每个分区启动一个 Python worker，处理整个分区的行迭代器。BF 查询完全在 Python 进程内完成，只进出 JVM 一次。

```python
def bf_filter_partition(rows):
    """Filter out rows whose fingerprint IS in the Bloom Filter."""
    bf = broadcast_bf.value
    for row in rows:
        fp = row["_fingerprint"]
        if fp is None or fp not in bf:
            yield row

df_candidates = df_current.rdd.mapPartitions(bf_filter_partition).toDF(df_current.schema)
```

### 约束

| 项目 | 处理 |
|------|------|
| `left_anti_join` | 不变（Step 5） |
| `build_bloom_filter` | 不变 |
| `broadcast_bf` | 不变 |
| null 指纹 | 保留（与原逻辑一致） |
| Schema | `toDF(df_current.schema)` 保持列结构 |

### Benchmark 扩展

`benchmark_bloom_filter.py` 新增压测模式对比：

| Mode | 实现 | 模拟目标 |
|------|------|---------|
| `direct` | 逐元素 `bf.add` + 逐元素 `in bf` | `F.udf` 逐行 |
| `batch` | 批量 `bf.add` + 逐个 `in bf` 在同一循环 | `mapPartitions` 批处理 |

输出对比表：
```
Mode      | Size  | Build(s) | Memory(MB) | Throughput(rows/s) | FP Rate
direct    | 10000 | 0.0234   | 0.8        | 427,350            | 0.0080
batch     | 10000 | 0.0234   | 0.8        | 427,350            | 0.0080
```

> 注：standalone benchmark 无法模拟完整的 Spark UDF 序列化开销。差异在 Build/Throughput 列——batch 模式通过消除逐元素的高层封装调用获得吞吐提升。实际 Spark 环境中差异更大（因为避免了 Arrow 序列化）。

---

## S2 — 报告二次下钻

### 总架构

```
[主挖掘] → [Bundle] → [LLM 研判] → [主报告]
                                         │
                                    ┌────┘
                                    ▼
                          ReportGenerator
                          high_risk_entities ← cross_index_evidence_chain (Top 5)
                                    │
                                    ▼
                          TaskOrchestrator
                          if entities and depth < max_depth:
                              create child task_execution
                                    │
                                    ▼
                          DeltaMiningExecutor
                          executeEntityMine(entities, timeRange)
                          │  ┌─ sec-host-*: {bool filter entity}
                          │  ├─ sec-network-*: ...
                          │  └─ ...18 indices
                          ▼
                    [结果合并 → Bundle → LLM 研判 → 补充报告]
                                    │
                                    ▼
                    主报告.drill_down_reports += [补充报告]
```

### 数据流

```
Step 1: 提取实体
─────────────────
report_generator.py: generate()
  新增 high_risk_entities 字段
  来源: cross_index_evidence_chain (已排序)
  选取: Top 5 (可配置) 或 event_count > threshold
  输出: [{"type": "ip", "value": "10.1.2.3", "event_count": 15, "indices_seen": ["sec-host-*"]}, ...]

Step 2: 触发子任务
─────────────────
TaskOrchestrator.executeTask()
  在 report 创建后（行 ~105）
  if hasHighRiskEntities(report) and mining_depth < max_depth:
      childId = taskConfigService.createChildTask(parentId, entities)
      deltaMiningExecutor.executeEntityMine(childId, entities, timeRange)

Step 3: 实体感知查询
─────────────────
DeltaMiningExecutor.executeEntityMine(taskId, entities, timeRange)
  for each entity in entities:
      boolQuery = should([
          term("src_ip", entity.value),
          term("hostname", entity.value),
          term("user_name", entity.value)
      ])
      for each index in ALL_INDICES (18):
          pitSearch(index, boolQuery, timeRange)
  合并结果 → 去重 → 输出

Step 4: 补齐管道
─────────────────
  查询结果 → EvidenceBundleCompressor → PythonAgentClient.analyze() → 补充报告

Step 5: 报告合并
─────────────────
  主报告.drill_down_reports.append(补充报告)
```

### 关键设计

#### 实体选择策略
- 来源：`cross_index_evidence_chain` 按 `event_count` 降序排列
- 选取 Top 5 entity
- 至少跨 2 个索引的实体优先（已有跨索引关联）
- IP 类型实体优先（通常在多个索引中出现）

#### ES 查询策略
- 所有 18 索引并行查询
- 使用 `bool.should` + `terms` 匹配：`src_ip`、`hostname`、`user_name`
- 时间范围：与主挖掘相同的时间窗口
- 避免重复：`collapse` 按 `_fingerprint` 去重（若 fingerprint_fields 一致）

#### 深度控制
- `task_execution` 表新增 `mining_depth INTEGER DEFAULT 0` 列
- 主任务：`mining_depth = 0`
- 子任务：`mining_depth = parent.mining_depth + 1`
- `TaskOrchestrator`: `if child.mining_depth >= MAX_DEPTH(1) → skip`
- 保证了 `0 → 1` 一层下钻，不产生孙子任务

#### 报告合并
- `analysis_report` 表 `raw_result` JSONB 字段中新增 `drill_down_reports` 数组
- 补充报告的 schema 与主报告一致（title, summary, attack_chain, risk_assessment, ...）
- Markdown 渲染：`drill_down_reports` 渲染为独立章节"下钻分析"

### 兼容性
- 现有报告不包含 `high_risk_entities` 字段：不存在时不下钻
- 现有 `task_execution` 的 `mining_depth` 为 NULL：视为 0
- ES 查询走 PIT+search_after，与现有挖掘一致

### Rollback

| 组件 | 回退操作 |
|------|---------|
| report_generator.py | 移除 high_risk_entities 逻辑 |
| DeltaMiningExecutor | 保留 executeEntityMine 但不下钻 |
| DB migration | DROP COLUMN mining_depth |
| TaskOrchestrator | 移除触发逻辑 |
