# Incr3 — BF UDF 优化 + 报告二次下钻

## Goal

两步顺序执行：S1 消除 BF Python UDF 序列化瓶颈并量化提速比 → S2 基于 AI 报告中的跨索引实体自动触发二次挖掘+AI 研判，形成"挖→研判→再挖→再研判"闭环。

## Child Task Structure

| ID | Name | Dependencies |
|----|------|-------------|
| S1 | BF UDF 性能优化 + Benchmark 对比 | Incr2 完成 |
| S2 | 报告二次下钻：关联补齐 + AI 研判 | S1 完成 |

## Background

### S1 背景
当前 `mining_historical_diff.py:275-282` 使用 `F.udf(bf_filter_udf, "boolean")`，每行触发 Python ↔ JVM 序列化。Incr2 已完成 BF 的其他优化（CLI 参数、pybloom-live 强制、动态容量、广播序列化），UDF 性能优化被标记为 deferred to Incr3。

### S2 背景
`ReportGenerator` 产出 `cross_index_evidence_chain`——结构化的跨索引实体关联数据（按 event_count 降序排列），但仅用于展示。报告是管道的终点，不具备"根据发现再去挖"的能力。原始 roadmap 的 C3 定义此方向为"报告结论驱动二次挖掘"。

## Resolved Decisions

| # | 决策 | 选择 | 理由 |
|---|------|------|------|
| D1 | BF UDF 优化方式 | `F.udf` → `rdd.mapPartitions` | 保留 `left_anti_join`，改动最小 |
| D2 | 下钻范围 | 关联补齐 | `cross_index_evidence_chain` 已有结构化实体数据 |
| D3 | 下钻 AI 研判 | 补齐数据走第二轮 LLM 分析 | 核心价值是 AI 看到新数据后的新洞察 |
| D4 | 深度控制 | `mining_depth: 1` | 一次下钻，不产生孙子任务 |
| D5 | 触发机制 | Auto：TaskOrchestrator 在 report 创建后检测 | 无需人工介入 |

## Requirements

### S1 — BF UDF 优化

| ID | 描述 | 验证方式 |
|----|------|---------|
| R1 | `bf_filter_udf` 从 `F.udf` 改为 `rdd.mapPartitions` 批处理 | 逻辑等价（null 保留，BF 匹配丢弃） |
| R2 | `left_anti_join` 不变 | 无修改 |
| R3 | `benchmark_bloom_filter.py` 扩展 `--mode both` 输出对比 | `direct` 和 `batch` 两行吞吐量数据 |

### S2 — 报告二次下钻

| ID | 描述 | 验证方式 |
|----|------|---------|
| R4 | `report_generator.py` 从 `cross_index_evidence_chain` 提取 `high_risk_entities` Top 5 | 报告包含结构化实体列表 |
| R5 | `task_execution` 表新增 `mining_depth` 列（默认 0） | `V6__add_mining_depth.sql` 可执行 |
| R6 | `TaskOrchestrator` 在 report 创建后检测实体并创建子任务 | 实体存在且 depth < 1 时触发 |
| R7 | `DeltaMiningExecutor` 新增 `executeEntityMine()` 跨 18 索引查询 | 返回匹配实体的事件列表 |
| R8 | 补充报告通过 `drill_down_reports` 字段追加到主报告 | JSON 结构正确，Markdown 可渲染 |

## Acceptance Criteria

### S1
- [ ] S1-A1: `mapPartitions` 实现与原 `F.udf` 逻辑等价
- [ ] S1-A2: benchmark 输出含 `direct` 和 `batch` 两种吞吐量数据
- [ ] S1-A3: 304 Python 测试全部通过
- [ ] S1-A4: flake8 clean（mining 脚本 + benchmark 脚本）

### S2
- [ ] S2-A1: `report_generator.py` 产出 `high_risk_entities` 字段，格式如 `[{type, value, event_count, indices_seen}]`
- [ ] S2-A2: `DeltaMiningExecutor.executeEntityMine()` 对所有 18 索引返回匹配实体的事件
- [ ] S2-A3: `TaskOrchestrator` 子任务创建逻辑在 entity 存在时触发
- [ ] S2-A4: `mining_depth: 1` 深度控制生效（子任务不再创建下一代下钻）
- [ ] S2-A5: 补充报告包含完整的 LLM 研判结果
- [ ] S2-A6: 两步报报告可读：主报告 + `drill_down_reports` 数组

## Out of Scope

- 纵深挖掘（时间窗口扩展 — 留 Incr4）
- 分析师手动反馈回路
- 实体过滤在 Airflow DAG 中的集成（使用 Java 本地执行路径）
- BF + left_anti_join 合并优化
