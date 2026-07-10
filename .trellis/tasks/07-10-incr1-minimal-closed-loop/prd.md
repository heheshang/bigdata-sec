# Incr1 — 最小闭环验证 (5核心索引 × 全链路贯通)

## Goal

在现有 4 索引基础上扩展至 5 个核心安全索引，补齐历史差集模式（left_anti_join + Bloom Filter），对齐 agent-bundle 格式，引入 Airflow 顶层编排，验证"挖掘 → 压缩 → AI 研判 → 跨索引报告"全链路可在 dev 环境正确运行。产出可作为后续增量扩展的基线。

## Dependencies

本任务依赖父任务 `threat-hunting-platform` 的整体架构决策（Airflow 编排、agent-bundle Schema、差集双模策略）。无其他子任务的阻塞依赖。

## Constraints

- 充分利用现有 Java/Python/Scala 代码，避免重复造轮子
- dev 环境：Spark local 模式、单节点 ES、Docker Compose 本地服务
- Python AI 研判复用现有 Claude API 集成
- Airflow 在 dev 环境以 Docker Compose 方式引入

## Existing Code vs Gap

| Area | Current | Target (Incr1) | What to build/change |
|------|---------|----------------|---------------------|
| ES Indices | 4 (host/network/app/audit) | 5 (add auth) | 新增 auth 索引模板 + 数据生成脚本 |
| Pipeline exec | Scala Orchestrator only | Airflow DAG → spark-submit | Airflow DAG 定义 + Java 服务 Airflow 客户端 |
| Diff mode | Incremental (PIT) | Incremental + Historical | 新增 PySpark 历史差集脚本 (left_anti_join + BF) |
| Evidence | GZIP JSON Lines | Agent-bundle JSON | 新增 bundle 生成模块 (实体聚合/去重/时序化) |
| Cross-index report | Single-source | Cross-source | 增强报告生成器，标注跨索引关联 |
| CI | None | Basic CI | GitHub Actions: Java build + Python test + E2E smoke |

## Requirements

### R1 — 扩展 ES 索引至 5 核心
- 新增 auth_log 索引模板（认证日志：login/logout/fail/MFA），纳入公共字段规范
- 为 5 个索引生成模拟样本数据（用于 dev 调试）
- 公共字段规范强制：@timestamp、event.type、source.ip、destination.ip、host.name、message

### R2 — 历史差集挖掘 (PySpark)
- 基于 HDFS Parquet 基线的 left_anti_join 实现
- 基线构建：每日全量 Parquet 快照，按 (index_name, dt=YYYY-MM-DD) 分区
- 增量差集：当前窗口 vs 基线合并去重，输出新增事件
- Bloom Filter 预过滤优化（基线侧构建 BF，join 前粗筛）
- 支持自定义指纹字段配置化

### R3 — Agent-bundle 证据压缩
- 按实体（src_ip / hostname）聚合多索引事件
- 时序排序 + 冗余消除（相同 event_type/src/dst 短时重复归并）
- bundle JSON Schema：bundle_id, entity, time_range, summary, statistics, timeline
- 大小 ≤ 10KB / bundle
- 跨索引关联事件合入同一 bundle

### R4 — Airflow 顶层编排
- Docker Compose 引入 Airflow (dev: LocalExecutor, pro: CeleryExecutor)
- DAG 定义：每个索引一个独立 spark-submit 任务节点 → 聚合节点 → 回调 Java AI 研判
- Java 服务新增 AirflowClient：触发 DAG、轮询状态

### R5 — 跨索引安全报告增强
- 报告模板新增"跨索引证据链"章节
- 显式标注关联关系（例如："防火墙日志索引 netflow 发现外联，同时主机日志 endpoint 记录可疑进程"）
- 支持 Markdown 导出

### R6 — 基础 CI
- GitHub Actions: Java compile + test, Python lint + pytest, E2E smoke test
- 不要求 Docker 构建或部署（留待后续增量）

## Out of Scope (Incr1)

- 15-20 索引扩展（Incr2）
- 布隆过滤器调优与性能对比基准（Incr2）
- 报告二次下钻（Incr3）
- 分析师反馈回路（Incr3）
- 认证/鉴权/Kerberos（Incr4）
- 生产级 K8s 部署（Incr4）

## Acceptance Criteria

- [ ] ES 5 索引模板部署成功，模拟数据可写入/查询
- [ ] PySpark 历史差集脚本 dev 环境运行通过，输出结果符合预期
- [ ] Agent-bundle 生成验证：按实体聚合、≤10KB、Schema 合规
- [ ] Airflow DAG 在 dev Docker Compose 中启动，单索引 spark-submit 任务执行成功
- [ ] Java 服务通过 AirflowClient 触发 DAG 并获取完成状态
- [ ] 全链路 E2E 测试：创建狩猎任务 → 挖掘 → bundle → AI 研判 → 跨索引报告
- [ ] CI pipeline Java + Python 测试通过
- [ ] 新增代码有单元测试覆盖（Java ≥80%，Python ≥70%）

## Decisions Made

| # | Question | Decision |
|---|----------|----------|
| D1 | Pipeline 编排引擎 | Airflow 顶层编排 + Scala PipelineOrchestrator 作业内编排 |
| D2 | 任务结构 | 父任务 + 子任务增量交付 |
| D3 | Dev Airflow 部署 | 独立 `docker-compose.airflow.yml`，独立 PG 元数据库 |
| D4 | Agent-bundle 生成层 | PySpark 脚本内完成，与历史差集同 Application |

## Open Questions

无阻塞性问题。当前决策已足够进入技术设计。
