# Incr5 — 分析师反馈回路

## Goal

打通 `PENDING_MANUAL_REVIEW` 状态的操作链路，让分析师能 approve/dismiss 报告，误报实体被记录并在后续下钻中自动排除，形成"挖掘→研判→审核→排除"闭环。

## Background

当前 `PENDING_MANUAL_REVIEW` 状态（CRITICAL 风险或 LLM 标记时触发）没有任何 API 可以消费——状态机支持 `{SUCCESS, FAILED}` 但无代码实现。`analysis_feedback` 表和误报排除机制完全不存在。

## Resolved Decisions

| # | 决策 | 方案 | 理由 |
|---|------|------|------|
| D1 | 范围 | 选项 A | 打通 review 链路 + 误报存储 + entity 查询排除 |
| D2 | 误报粒度 | entity 级别 | 分析师 dismiss 具体 entity，非整个报告 |
| D3 | 排除范围 | `executeEntityMine` 跳过已 dismiss 实体 | Java 端过滤，不改 ES 查询 |
| D4 | 不处理 | Python 基线排除、全报告 dismiss、误报恢复 | 留 Incr6 |

## Requirements

| ID | 描述 | 文件 |
|----|------|------|
| R1 | `POST /api/v1/tasks/{id}/review?action=approve|dismiss&reason=...` 端点 | `TaskController.java` |
| R2 | `approve` → 状态变 `SUCCESS` | `TaskConfigService.java` |
| R3 | `dismiss` → 状态变 `FAILED` + 实体存入 `analysis_feedback` 表 | `TaskConfigService.java` |
| R4 | `V8__analysis_feedback.sql` — 新表存储 dismissed entity | migration |
| R5 | `executeEntityMine()` 查询前过滤已 dismiss 实体 | `DeltaMiningExecutor.java` |
| R6 | 现有测试无回归 | pytest + mvn |

## Acceptance Criteria

- [ ] `POST /api/v1/tasks/{id}/review?action=approve` → 状态 `SUCCESS`
- [ ] `POST /api/v1/tasks/{id}/review?action=dismiss&reason=误报` → 状态 `FAILED` + `analysis_feedback` 写入
- [ ] `analysis_feedback` 包含 entity_type, entity_value, action, reason, created_by
- [ ] `executeEntityMine()` 跳过 `analysis_feedback` 中已 dismiss 的实体
- [ ] Java compile clean
- [ ] 308 Python 测试通过

## Out of Scope

- Python 端基线排除
- 全报告 dismiss（当前按 entity 粒度）
- 误报恢复/重新纳入
-  Analyst 前端页面
