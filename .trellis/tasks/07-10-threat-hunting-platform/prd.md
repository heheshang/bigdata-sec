# 日志威胁狩猎一体化平台 — 挖掘+AI研判 Pipeline

## Goal

构建面向大规模安全日志的主动威胁狩猎一体化平台，覆盖 15–20 个 ES 索引的并行差集挖掘、证据智能压缩、AI 多索引关联研判，形成"挖掘+AI 研判"闭环，支撑安全运营团队在小时级内完成跨源威胁发现与分析。

## Task Structure

Parent task. Sub-tasks (independently verifiable increments):

| Child | Name | Scope | Status |
|-------|------|-------|--------|
| C1 | Incr1 — 最小闭环验证 | 5 核心索引 × 全链路贯通 | planning |
| C2 | Incr2 — 15–20 索引扩展 | 扩展至 15-20 索引 + 布隆过滤器优化 | pending |
| C3 | Incr3 — 自动化增强 | 报告结论驱动二次挖掘 + 分析师反馈回路 | pending |
| C4+ | CI/CD + 容器化 + 安全/认证 | 交付管线、安全加固 | pending |

## Background — Existing Codebase

当前代码库已实现五层架构（bigdata-sec-core / bigdata-sec-spark / bigdata-sec-python / bigdata-sec-es / deploy）：

- **ES 索引**: 已定义 4 个索引模板 (host, network, app, audit) 及 ILM 策略
- **增量挖掘**: Java 模块实现 PIT + search_after 增量挖掘 (DeltaMiningExecutor)，PostgreSQL 游标追踪
- **证据压缩**: GZIP JSON Lines + 13 字段白名单过滤 + SHA-256 内容去重
- **Spark Pipeline**: Scala 实现 PipelineOrchestrator (LogIngest → FieldNormalize → RuleMatch)，支持 checkpoint/重试/零行策略
- **AI研判**: Python 模块实现 LLM Agent (Claude API)、Structurizer、ThreatRuleEngine (6 条规则)、ReportGenerator (Markdown/JSON)
- **任务编排**: Java @Async 编排器 + 状态机 (10 states) + 超时监视器 + YARN Job Killer
- **可观测性**: Prometheus + Grafana 仪表盘
- **数据库**: PostgreSQL + Flyway 迁移 (V1-V5)
- **部署脚本**: Spark submit / ES init shell 脚本, docker-compose 本地开发

## Cross-Child Requirements (Applicable to All Increments)

这些约束适配所有子任务，各子任务按自身 scope 选择实现程度：

### F1 多索引并行挖掘
支持通过配置管理 15–20 个 ES 索引，挖掘过程逻辑独立、可并行，单索引失败不影响其他索引。

### F2 双模差集计算
- **增量模式** (已有): PIT + search_after，PostgreSQL 游标追踪
- **历史差集模式**: left_anti_join + Bloom Filter，HDFS Parquet 基线
- 基线按 index_name + dt=YYYY-MM-DD 分区，保留 90 天

### F3 证据压缩 — agent-bundle
按安全实体聚合 (src_ip/hostname/user_sid)，单 bundle ≤ 10KB，包含实体/时间范围/摘要/时间线/统计

### F4 Pipeline 编排
- Airflow 顶层编排 (并行 spark-submit 每个索引的任务节点)
- Scala PipelineOrchestrator 保留为 Spark 作业内 stage 引擎
- Java 服务通过 Airflow REST API 触发 DAG

### F5 AI Agent 研判
自动读取 bundle → 标准化 Prompt → LLM (Claude) → 恶意判定 + 置信度 + ATT&CK 映射

### F6 跨索引安全报告
融合多索引证据与 AI 研判定性，ES 存储，Markdown/HTML/PDF 导出

### F7 任务与产物管理
任务历史、bundle/报告检索、多维过滤

### F8 环境配置管理
dev/pro 模板、敏感配置加密

### NFRs
- 15–20 索引 × 10TB/日：单次 ≤ 2h，可线性扩展至 30 索引
- Java 多副本 + Airflow HA + YARN HA + 3 次重试
- Kerberos + JWT + LLM 脱敏
- 精确一次语义 + HDFS 完整性校验
- 新增索引仅需配置，不改代码
- ELK 结构化日志 + Grafana 告警

## Out of Scope (Platform-wide)

- Frontend UI（纯 API 层）
- 实时流处理（batch 模式）
- 多租户隔离
- LLM 微调（prompt-only）
- 规则自动生成

## Acceptance Criteria (Parent Level)

- [ ] 所有子任务独立完成并验证
- [ ] 跨子任务的集成验收测试通过
- [ ] 端到端 pipeline 在 dev 环境运行通过
- [ ] 架构文档同步更新
