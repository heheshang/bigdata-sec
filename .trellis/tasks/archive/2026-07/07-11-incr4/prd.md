# Incr4 — 纵深挖掘（时间窗口扩展）

## Goal

修正在 Incr3 中 `triggerDrillDown()` 传入 `null, null` 作为时间范围的 bug，改为从 `task_config.params` 读取 `window_start`/`window_end` 并前后扩展，使实体下钻在合理有界的时间窗口内进行。

## Background

Incr3 实现的报告二次下钻中，`executeEntityMine()` 的时间参数被传为 `null, null`（`TaskOrchestrator.java:174`），导致 ES 查询不设时间过滤——搜索 ALL TIME。这在生产环境不可接受（全表扫描 18 索引 × 全部历史数据）。

`task_config.params` JSONB 已存储 `window_start` 和 `window_end`（格式 `2026-07-10T00:00:00Z`），由 Airflow DAG conf 写入。`executeEntityMine()` 的 ES 查询已支持可选时间范围过滤（`scanEntityIndex()` 行 136：仅当 timeStart/timeEnd 均非 null 时添加 range 子句）。

## Requirements

| ID | 描述 | 验证方式 |
|----|------|---------|
| R1 | `triggerDrillDown()` 从 `config` 的 `params` 字段解析 `window_start`/`window_end` | 正确解析 JSONB，提取 ISO8601 字符串 |
| R2 | 时间窗口前后扩展：`window_start - 7天`, `window_end + 1天` | Java `Instant` 计算正确 |
| R3 | 扩展后的窗口传给 `executeEntityMine()` 替代 `null, null` | ES 查询生成带 `@timestamp range` 的请求 |
| R4 | 解析/计算异常有保护（缺字段时仍传 null = ALL TIME，不崩溃） | try-catch 兜底 |

## Acceptance Criteria

- [ ] `triggerDrillDown()` 调用 `executeEntityMine(entities, expandedStart, expandedEnd)` 而非 `(entities, null, null)`
- [ ] 扩展逻辑：start - 7d, end + 1d
- [ ] `params` 缺 `window_start` 或 `window_end` 时优雅降级（log warn + 传 null）
- [ ] Java `mvn compile -q` 通过
- [ ] 现有 308 Python 测试无回归

## Out of Scope

- 可配置扩展幅度（look_back_hours 等参数 — 留 Incr5）
- 智能扩展（按风险等级动态调整）
- DAG conf 层面的参数传递改造
