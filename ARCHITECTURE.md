# BigDataSec 架构文档

## 项目概述

BigDataSec 是一个大数据安全分析平台，从 Elasticsearch 收集安全日志，通过 Spark 进行大规模计算处理后，由 AI Agent 进行智能化威胁研判，最终生成安全分析报告。

## 模块结构

```
bigdata-sec/                          Root POM (Maven multi-module)
├── bigdata-sec-core/                 Java Spring Boot 后端
│   ├── bigdata-sec-api/              REST API 入口 (Port 8080)
│   ├── bigdata-sec-service/          业务逻辑层
│   ├── bigdata-sec-common/           共享组件 (ES/证据/熔断)
│   └── bigdata-sec-dal/             Flyway 数据库迁移
├── bigdata-sec-python/               Python AI 研判应用
├── bigdata-sec-spark/                Scala Spark 大数据计算
├── bigdata-sec-es/                   ES 索引模板 & ILM 策略
├── bigdata-sec-web/                  Web 前端 (预留)
├── deploy/                           部署脚本 & 配置
└── docker/                           Docker Compose 编排
```

## 六层架构

### 1. API 网关层 (bigdata-sec-api)

Spring Boot 3.2, Java 17. 提供 3 个 REST 控制器:

| 控制器 | 路径 | 端点 |
|--------|------|------|
| TaskController | `/api/v1/tasks` | POST 创建/启动/审核/取消, GET 查询/列表 |
| CallbackController | `/api/v1/hunt/tasks/{id}/callback` | POST Airflow 回调 (HMAC 签名) |
| ReportController | `/api/v1/reports` | GET 报告查询/列表 |

基础设施:
- `IdempotencyInterceptor` — 幂等性拦截 (SELECT...FOR UPDATE)
- `ElasticsearchClient` (auto-config) — ES 客户端 (Spring Boot auto-config, 可选 Basic Auth)
- `AppConfig` — RestTemplate (10s/30s 超时)
- AsyncConfig — 线程池 (core 4, max 8, queue 100)

### 2. 后端服务调度层 (bigdata-sec-service)

核心任务编排引擎, 使用 `@Async` + 线程池, 无消息队列依赖。

#### TaskOrchestrator — 任务执行流程

```
1. 查询 task_config
2. 解析索引名称: "sec-{taskType}-*"
3. INSERT task_execution (RUNNING)
4. ES 增量挖掘 (PIT + search_after, 5000/page)
5. 证据压缩 (11字段过滤 + SHA-256去重 + gzip)
6. 更新状态 → AI_PENDING
7. subprocess → Python run_agent.py
8. 威胁等级判定 + 人工审核判断
9. 条件: 纵深下钻 (top-5 entities, 扩展时间窗口)
10. 最终: SUCCESS / PENDING_MANUAL_REVIEW / FAILED
```

#### 辅助服务

| 服务 | 职责 |
|------|------|
| TaskConfigService | 14 个 JDBC 操作, reviewExecution @Transactional |
| AgentBundleService | Airflow 回调处理: 读 HDFS bundles → 合并 → Python 分析 |
| PythonAgentClient | subprocess 调 Python, 采样 50 事件, 失败时 mock fallback |
| AirflowClient | Airflow REST API: triggerDAG / getDagRunStatus |
| SparkJobKiller | YARN REST API: PUT apps/{id}/state KILLED |
| TaskTimeoutWatcher | @Scheduled 5min: RUNNING>2h / AI_PENDING>30m → FAILED |

### 3. 公共组件层 (bigdata-sec-common)

| 组件 | 职责 |
|------|------|
| DeltaMiningExecutor | PIT + search_after 增量挖掘, 19 索引 |
| DeltaMiningTracker | 游标持久化 (es_delta_cursor) |
| EvidenceBundleCompressor | gzipped JSONL, 11 字段, SHA-256 dedup |
| EvidenceFieldFilter | 13 核心字段定义, LRU 100K 去重缓存 |
| EsIndexManager | 模板/ILM/bootstrap/rollover |
| Resilience4j | es-mining CB: 50%阈值, 20窗口, 30s open |

### 4. 大数据计算层 (bigdata-sec-spark)

Spark 3.5, Scala 2.12, Kryo 序列化, Snappy 压缩。

```
LogMiningJob (CLI entry)
  → PipelineOrchestrator (3-stage, 3 retries)
    → LogIngestStage (JSON/Parquet 读取)
    → FieldNormalizeStage (timestamp→@timestamp)
    → RuleMatchStage (risk_level IS NOT NULL 过滤)
  → HDFS Parquet checkpoint
```

> 注意: Scala Spark 模块为核心独立实现。Airflow 路径实际调用的是 Python 的 `mining_historical_diff.py`(PySpark), 非此模块。

### 5. AI 研判应用层 (bigdata-sec-python)

#### 模块结构

```
bigdata_sec/
├── agent/
│   ├── run_agent.py          CLI 入口 — --input JSON
│   ├── langgraph_agent.py    LangGraph StateGraph (3 nodes)
│   ├── structurizer.py       事件解析/去重/截断
│   ├── analyzer.py           分析结果检查 (requires_review)
│   └── models.py             数据模型
└── report/
    ├── report_generator.py   报告生成 + 跨索引关联
    └── templates/
        └── markdown_template.py  Markdown 渲染
```

#### LangGraph Agent 状态图

```
threat_analyst (威胁分析) → risk_assessor (风险评估) → report_writer (报告生成)
                                                          │
                                                    should_continue? → END
```

#### 数据流

```
raw_events → Structurizer (dedup/truncation/sort) → LangGraphAgent (LLM分析)
  → AnalysisResultChecker → ReportGenerator → Markdown/JSON
```

#### 测试 (287 tests)

| 测试文件 | 测试数 |
|----------|--------|
| test_index_templates.py | 266 (ES mapping 验证) |
| test_langgraph_agent.py | 12 |
| test_report_generator.py | 12 |
| test_structurizer.py | 6 |

### 6. 持久化与存储层

#### Elasticsearch — 19 安全索引

| 分类 | 索引 |
|------|------|
| 网络层 | sec-host-\*, sec-network-\*, sec-firewall-\*, sec-dns-\*, sec-proxy-\* |
| 应用层 | sec-app-\*, sec-auth-\*, sec-audit-\* |
| 端点层 | sec-process-\*, sec-file-\*, sec-registry-\* |
| 云原生 | sec-cloud-\*, sec-container-\*, sec-kubernetes-\* |
| 威胁层 | sec-threat-\*, sec-alert-\*, sec-vulnerability-\* |
| 其他 | sec-email-\*, sec-dlp-\* |

ILM 生命周期: Hot(50GB/1d rollover) → Warm(30d force-merge) → Delete(180d)

#### PostgreSQL — 6 张核心表

| 表 | 用途 | 关键字段 |
|----|------|---------|
| task_config | 任务配置 | params::jsonb |
| task_execution | 执行记录 | status(task_status enum), es_delta_cursor, mining_depth |
| analysis_report | 分析报告 | raw_result::jsonb, drill_down_reports |
| audit_log | 审计 | detail::jsonb, ip_address::inet |
| task_idempotency | 幂等性 | TTL 24h |
| analysis_feedback | 驳回反馈 | entity-level dismiss |

#### 任务状态机

```
PENDING → QUEUED → RUNNING → AI_PENDING → PENDING_MANUAL_REVIEW → SUCCESS
                                            ↘ SUCCESS (auto)
PENDING / QUEUED / RUNNING → CANCELLED
任何异常 → FAILED
```

## 部署架构

### Docker Compose — 基础服务
- PostgreSQL 16 (:5432)
- Elasticsearch 8.11 (:9200)
- Prometheus 2.45 (:9090) + Grafana 10.2 (:3000)
- Java API (Port 8080)
- Python Agent (dev profile)
- Spark (dev profile)
- Web 前端 (dev profile)

### Docker Compose — Airflow
- Airflow 2.8.0 (Webserver :8081, Scheduler)
- 独立 PostgreSQL (:5433)
- 隔离网络

### Host Services (native)
- Java API + 监控
- Python AI Agent (LangGraph + ChatOpenAI)
- Scala Spark (LogMiningJob)

## 关键技术决策

1. **无消息队列**: 系统完全依赖 `@Async` + 线程池 + subprocess + HTTP callback
2. **Python 集成**: 通过 subprocess 调用, 非 HTTP/REST
3. **LLM fallback**: 无 API Key 时降级为 mock 分析
4. **增量挖掘**: PIT + search_after, 每个 (index, task) 独立游标
5. **Circuit Breaker**: es-mining CB 保护 ES 避免级联故障
6. **Airflow 备用**: Airflow 路径不活跃, 主路径由 TaskOrchestrator 直接驱动

## 补充说明

- `bigdata-sec-web/` — 前端项目, 独立技术栈
- `bigdata-sec-es/` — 仅包含 ES 索引模板 JSON 和 ILM 策略
- `bigdata-sec-dal/` — 仅包含 Flyway SQL 迁移文件
- 系统总计约 1,500 行 Java, 500+ 行 Python, 300+ 行 Scala
