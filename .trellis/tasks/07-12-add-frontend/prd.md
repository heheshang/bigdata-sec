# 前端项目搭建与后端 API 集成

## Goal

为 BigData SOC 安全运营平台搭建前端用户界面，集成后端 REST API，提供安全运营人员可视化的任务管理和报告查看能力。

## 项目背景

- 后端 Spring Boot API 运行在 `:8080`，API 前缀 `/api/v1/`
- 当前无认证中间件，API 对外开放
- Docker Compose 已配置 postgres/elasticsearch/api/python/spark/prometheus/grafana
- 项目根目录 `bigdata-sec/` 下，前端尚无目录

### 后端现有 API

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/api/v1/tasks` | 创建任务 (支持 Idempotency-Key) |
| POST | `/api/v1/tasks/{id}/start` | 启动任务执行 |
| POST | `/api/v1/tasks/{id}/review?action=approve/dismiss` | 人工审核 |
| POST | `/api/v1/tasks/{id}/cancel` | 取消任务 |
| GET | `/api/v1/tasks/{id}` | 查询任务详情 |
| GET | `/api/v1/tasks?page=0&size=20` | 分页列表 |
| GET | `/api/v1/reports` | 报告列表 (可选 taskId 过滤) |
| GET | `/api/v1/reports/{id}` | 报告详情 |

### 业务概念

- **任务 (Task)**: 安全挖掘任务，有 task_name, task_type (host/network/app/audit), params
- **任务状态**: PENDING → QUEUED → RUNNING → AI_PENDING → PENDING_MANUAL_REVIEW → SUCCESS/FAILED/CANCELLED
- **报告 (Report)**: AI 研判生成的威胁分析报告
- **审核 (Review)**: 高风险任务需要人工 approve/dismiss

## 技术选型

| 项 | 选择 |
|---|------|
| 框架 | Vue 3 + TypeScript |
| 构建工具 | Vite |
| UI 组件库 | Element Plus |
| 包管理器 | pnpm |
| 项目目录 | `bigdata-sec-web/`（根目录） |
| API 代理 | Vite proxy（开发期） |

## Requirements

### R1: 仪表盘 — 运营概览
- 统计卡片：任务总数、运行中、成功、失败
- 近期任务状态趋势展示

### R2: 任务管理
- R2.1: 任务列表 — 分页显示，支持按状态/类型过滤
- R2.2: 创建任务 — 表单：任务名称、类型 (host/network/app/audit)、参数 JSON
- R2.3: 任务详情 — 基本信息 + 状态流转历史
- R2.4: 任务操作 — 启动、取消、审核 (approve/dismiss)

### R3: 报告查看
- R3.1: 报告列表 — 可选按任务过滤
- R3.2: 报告详情 — 展示威胁摘要、攻击链、风险评估、受影响资产、建议

## Acceptance Criteria

- [ ] AC1: 仪表盘正确显示后端统计数据
- [ ] AC2: 任务列表分页加载，过滤功能正常
- [ ] AC3: 创建任务表单提交后任务出现在列表中
- [ ] AC4: 可启动/取消/审核任务，状态正确更新
- [ ] AC5: 报告列表和详情数据正确展示
- [ ] AC6: `pnpm dev` 开发服务器正常启动，Vite proxy 转发到后端 `:8080`

## Out of Scope

- 用户认证/登录功能（后端无认证中间件）
- WebSocket 实时推送（后续可加）
- 任务编辑/删除（后端仅支持创建和取消）
- Spark / Python 服务的管理界面
