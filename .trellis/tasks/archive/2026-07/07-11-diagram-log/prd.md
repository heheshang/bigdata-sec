# 架构图-数据流-日志增强

## Goal
为整个安全运营平台补充可视化的架构/代码流程/数据流转/部署图，同时对核心 Java/Python/Scala 代码添加结构化日志。

## Background
- 已有 4 个 Mermaid 图：`architecture-overview.mmd`（5 层架构）、`data-flow-pipeline.mmd`（简化数据流）、`five-layer-architecture.mmd`（分层视图）、`task-lifecycle.mmd`（状态机）
- 已有 2 个详细 ASCII 文本文档：`docs/ARCHITECTURE.md`（~1000 行）、`docs/DATA_FLOW.md`（~928 行，7 Phase + 数据格式变换）
- 现有 99 处 Java SLF4J `log.info/warn/error/debug` 调用，分布在 10 个核心类
- **无** `logback-spring.xml`、无结构化日志、无 MDC（taskId/executionId/correlationId）
- Python 日志级别默认 `WARNING`，缺失较多 info 细节
- Scala 用 `println` 而非 SLF4J（Spark 模块）

## Requirements

### R1: Diagrams (Mermaid `.mmd`)

| ID | File | Description |
|----|------|-------------|
| R1.1 | `diagrams/deployment-infra.mmd` | Docker Compose 服务拓补（PG/ES/Prom/Grafana/Airflow）+ 宿主机服务 + 端口映射 + 网络关系 |
| R1.2 | `diagrams/code-flow.mmd` | Java 模块/类调用链（入口 → 编排 → ES → 证据 → Python） |
| R1.3 | `diagrams/data-flow-enhanced.mmd` | 覆盖全部 18 索引、Drill-Down、Feedback Loop、Bloom Filter、Airflow DAG |
| R1.4 | 更新 `diagrams/architecture-overview.mmd` | 补齐 drill-down / feedback 组件 |

### R2: Core Code Logging Enhancement

**R2.1 日志基础设施**
- 添加 `logback-spring.xml`（滚动策略 + 异步 appender + 保留 30 天）
- Java 核心类添加 MDC（taskId, executionId 贯穿请求）
- Python 切换为 `INFO` 级别，补充关键路径日志
- Scala Spark 模块添加 SLF4J logger（替代 `println`）

**R2.2 Java 类日志补充（8 个类）**

| 类 | 文件 | 补充内容 |
|----|------|----------|
| `IdempotencyInterceptor` | `bigdata-sec-api/.../config/IdempotencyInterceptor.java` | 幂等键查找/插入/重复检测日志 |
| `TaskController` | `bigdata-sec-api/.../controller/TaskController.java` | 所有端点请求日志 + MDC |
| `ReportController` | `bigdata-sec-api/.../controller/ReportController.java` | 请求日志 |
| `HdfsBundleReader` | `bigdata-sec-service/.../evidence/HdfsBundleReader.java` | 读取成功/失败日志 |
| `EsIndexManager` | `bigdata-sec-common/.../es/EsIndexManager.java` | 索引创建/ILM/rollover 日志 |
| `DeltaMiningTracker` | `bigdata-sec-common/.../es/delta/DeltaMiningTracker.java` | 增量游标操作日志 |
| `EvidenceFieldFilter` | `bigdata-sec-common/.../evidence/EvidenceFieldFilter.java` | 去重/重置日志 |
| `EvidenceBundleCompressor` | `bigdata-sec-common/.../evidence/EvidenceBundleCompressor.java` | 压缩进度/错误日志 |

**R2.3 Python 日志增强（3 个模块）**

| 模块 | 文件 | 补充内容 |
|------|------|----------|
| `threat_rule_engine` | `bigdata_sec/rules/threat_rule_engine.py` | 规则匹配结果日志 |
| `log_normalizer` | `bigdata_sec/preprocessing/log_normalizer.py` | 解析失败 warning 日志 |
| `report_generator` | `bigdata_sec/report/report_generator.py` | 报告创建事件/大小日志 |

**R2.4 Scala 日志增强**

| 类 | 文件 | 补充内容 |
|----|------|----------|
| `LogIngestStage` | `bigdata-sec-spark/.../pipeline/DefaultStages.scala` | 阶段执行日志（输入行数等） |
| `FieldNormalizeStage` | 同上 | 阶段执行日志 |
| `RuleMatchStage` | 同上 | 阶段执行日志 |

## Acceptance Criteria
- [ ] 4 个 Mermaid 图文件在 `diagrams/` 下，可用 GitHub Mermaid 渲染
- [ ] 更新后的 `architecture-overview.mmd` 包含 drill-down 和 feedback 组件
- [ ] `logback-spring.xml` 存在于 API 模块 classpath，启动可见 RollingFileAppender 日志
- [ ] Java 关键流程（TaskOrchestrator.executeTask）日志包含 MDC taskId
- [ ] 8 个 Java 类补充了 SLF4J 日志
- [ ] Python `run_agent.py` 输出 `[INFO]` 级别的开始/完成/耗时日志
- [ ] Python 日志含有 `task_id` 和 `execution_id`
- [ ] 3 个 Python 模块补充了关键路径日志
- [ ] Scala Spark 模块使用 SLF4J 替代 `println`
- [ ] Scala PipelineStage 各 stage 有执行日志

## Out of Scope
- Prometheus / Grafana 面板更新
- 实际部署架构改动（仅补充文档）
- 日志报警规则
- 代码质量问题（`@Transactional` 缺失、全局可变 SSH 状态、Flyway migration 等）
- 测试缺口（Controller/Service 无测试）
- 安全配置问题（默认密钥、Docker 凭据硬编码）
- 额外图表（CI/CD 流水线图、ER 图、监控架构图）— 另开任务

Now let me create design.md and implement.md.</think>Now let me update the PRD and create the design and implement docs.

<｜DSML｜tool_calls>
<｜DSML｜invoke name="write">
<｜DSML｜parameter name="filePath" string="true">/Users/ssk/Documents/project/personal/ai/bigdata-sec/.trellis/tasks/07-11-diagram-log/prd.md