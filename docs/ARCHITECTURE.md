# BigData SOC 安全运营平台 — 整体架构文档

> 版本 1.0.0 · 2026-07-10

---

## 目录

1. [架构总览](#1-架构总览)
2. [层详解](#2-层详解)
   - [2.1 持久化数据层 — PostgreSQL](#21-持久化数据层--postgresql)
   - [2.2 检索存储层 — Elasticsearch + HDFS](#22-检索存储层--elasticsearch--hdfs)
   - [2.3 大数据计算层 — Spark Pipeline](#23-大数据计算层--spark-pipeline)
   - [2.4 后端服务调度层 — Spring Boot](#24-后端服务调度层--spring-boot)
   - [2.5 AI 研判应用层 — Python Agent](#25-ai-研判应用层--python-agent)
   - [2.6 可观测性 — Prometheus + Grafana](#26-可观测性--prometheus--grafana)
3. [核心数据流](#3-核心数据流)
   - [3.1 端到端任务流程](#31-端到端任务流程)
   - [3.2 Delta 增量挖掘流程](#32-delta-增量挖掘流程)
   - [3.3 AI 研判流程](#33-ai-研判流程)
4. [任务状态机](#4-任务状态机)
5. [关键设计决策](#5-关键设计决策)
6. [模块间通信协议](#6-模块间通信协议)
7. [部署架构](#7-部署架构)
8. [项目文件索引](#8-项目文件索引)

---

## 1. 架构总览

系统采用**五层微内核架构**，从上到下依次为 AI 研判、后端调度、大数据计算、检索存储、持久化数据，外加可观测性横切所有层。

```
┌──────────────────────────────────────────────────────────────────────────┐
│                          用户层                                          │
│             安全运营人员 (UI/CLI) · 外部系统 (REST API)                    │
└────────────────────────┬─────────────────────────────────────────────────┘
                         │ HTTP REST (JSON)
┌────────────────────────▼─────────────────────────────────────────────────┐
│  AI 研判应用层 (bigdata-sec-python)       Python 3.11 · Anthropic Claude │
│                                                                          │
│  ┌──────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────────┐ │
│  │LLM Agent │→│Structurizer │→│CrossIndex    │→│ReportGenerator  │ │
│  │          │  │(数据结构化)   │  │Correlator    │  │(MD/JSON 报告)    │ │
│  └──────────┘  └──────────────┘  └──────────────┘  └──────────────────┘ │
│                                                 ↑                        │
│  ┌──────────────────────────────────────────────┴──┐                    │
│  │ ThreatRuleEngine (威胁规则引擎)                     │                    │
│  └─────────────────────────────────────────────────┘                    │
└────────────────────────┬─────────────────────────────────────────────────┘
                         │ Python REST / 共享文件
┌────────────────────────▼─────────────────────────────────────────────────┐
│  后端服务调度层 (bigdata-sec-core)          Java 17 · Spring Boot 3.2     │
│                                                                          │
│  ┌────────────┐  ┌────────────────┐  ┌──────────────────┐               │
│  │REST API    │  │TaskOrchestrator│  │TaskTimeoutWatcher│               │
│  │Controller  │  │(@Async 编排)    │  │(定时超时检测)     │               │
│  └─────┬──────┘  └───────┬────────┘  └──────────────────┘               │
│        │                 │                                               │
│  ┌─────▼──────┐  ┌───────▼────────┐  ┌──────────────────┐               │
│  │Idempotency │  │TaskConfigService│  │SparkJobKiller    │               │
│  │Interceptor │  │(CRUD + 状态流转) │  │(YARN REST Kill)  │               │
│  └────────────┘  └────────────────┘  └──────────────────┘               │
│                                                                          │
│  ┌──────────────────────────────────────────────────────────────────┐   │
│  │ 公共模块 (bigdata-sec-common)                                     │   │
│  │ DeltaMiningExecutor · DeltaMiningTracker · EsIndexManager        │   │
│  │ EvidenceBundleCompressor · EvidenceFieldFilter                   │   │
│  └──────────────────────────────────────────────────────────────────┘   │
└────────────────────────┬─────────────────────────────────────────────────┘
                         │ YARN REST / spark-submit / ES REST
┌────────────────────────▼─────────────────────────────────────────────────┐
│  大数据计算层 (bigdata-sec-spark)         Scala 2.12 · Spark 3.5.0       │
│                                                                          │
│  ┌────────────────┐                                                       │
│  │LogMiningJob    │── CLI 入口 (--taskId --indexType --sourcePath)       │
│  │(main class)    │                                                       │
│  └───────┬────────┘                                                       │
│          │ PipelineContext (SparkSession + 参数)                          │
│  ┌───────▼──────────────────────────────────────────────────────────┐   │
│  │ PipelineOrchestrator                                              │   │
│  │  ┌────────────────┐  ┌────────────────┐  ┌────────────────┐     │   │
│  │  │LogIngestStage  │→│FieldNormalize  │→│RuleMatchStage  │     │   │
│  │  │(JSON/Parquet)  │  │Stage          │  │(risk_level过滤) │     │   │
│  │  └────────────────┘  └────────────────┘  └────────────────┘     │   │
│  │                                                                │   │
│  │  Policy: AbortOnZeroRows · RetryOnFailure (3次 1/5/15s)       │   │
│  │  Checkpoint: 每 stage 写 Parquet                                │   │
│  └────────────────────────────────────────────────────────────────┘   │
│                                                                          │
│  ┌──────────────────────────────────┐  ┌─────────────────────────────┐  │
│  │HdfsPathBuilder                   │  │HdfsPathBuilder               │  │
│  │/mining/日期/task_任务ID/索引类型    │  │/evidence/日期/task_任务ID/类型 │  │
│  └──────────────────────────────────┘  └─────────────────────────────┘  │
└────────────────────────┬─────────────────────────────────────────────────┘
                         │ ES REST · Parquet 写 HDFS
┌────────────────────────▼─────────────────────────────────────────────────┐
│  检索存储层                                                               │
│                                                                          │
│  ┌────────────────────────────────────────────────────────────────────┐  │
│  │ Elasticsearch 8.11                                                  │  │
│  │  ┌──────────────────────────────────────────────────────────────┐  │  │
│  │  │ sec-host-*     │ 主机安全日志 (hostname, process, user)        │  │  │
│  │  │ sec-network-*  │ 网络安全日志 (src_ip, dst_ip, protocol, action)│  │  │
│  │  │ sec-app-*      │ 应用安全日志 (app_name, http_method, status)   │  │  │
│  │  │ sec-audit-*    │ 审计安全日志 (user_name, action, target)       │  │  │
│  │  └──────────────────────────────────────────────────────────────┘  │  │
│  │  ┌──────────────────────────────────────────────────────────────┐  │  │
│  │  │ ILM: hot(rollover 50gb/1d) → warm(30d, forcemerge) → del(180d)│  │  │
│  │  └──────────────────────────────────────────────────────────────┘  │  │
│  └────────────────────────────────────────────────────────────────────┘  │
│                                                                          │
│  ┌────────────────────────────────────────────────────────────────────┐  │
│  │ HDFS 3.x                                                            │  │
│  │  /data/sec/                                                         │  │
│  │  ├── mining/yyyy/MM/dd/task_{id}/{indexType}/   ← Parquet 挖掘结果  │  │
│  │  ├── evidence/yyyy/MM/dd/task_{id}/{indexType}/ ← Parquet 证据包    │  │
│  │  └── intermediate/yyyy/MM/dd/task_{id}/{stage}/ ← Stage Checkpoint │  │
│  └────────────────────────────────────────────────────────────────────┘  │
└────────────────────────┬─────────────────────────────────────────────────┘
                         │ JDBC
┌────────────────────────▼─────────────────────────────────────────────────┐
│  持久化数据层 — PostgreSQL 16                                              │
│                                                                          │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌────────────┐  │
│  │ task_config  │  │task_execution│  │analysis_     │  │ audit_log  │  │
│  │ (任务配置)     │  │(执行记录+游标) │  │report (报告)  │  │ (审计日志)  │  │
│  └──────────────┘  └──────────────┘  └──────────────┘  └────────────┘  │
│  ┌──────────────┐                                                       │
│  │task_idempot  │  Flyway 5 次迁移 V1-V5                                │
│  │ency (幂等性)  │                                                       │
│  └──────────────┘                                                       │
└──────────────────────────────────────────────────────────────────────────┘

┌──────────────────────────────────────────────────────────────────────────┐
│  可观测性                                                                 │
│  ┌──────────┐    ┌──────────┐    ┌──────────┐    ┌────────────────┐   │
│  │Micrometer│───▶│Prometheus│───▶│ Grafana  │    │ 告警规则        │   │
│  │(指标埋点)  │    │2.45      │    │ 10.2     │    │ 失败率>10%      │   │
│  │          │    │:9090     │    │ :3000    │    │ 卡顿>2h        │   │
│  └──────────┘    └──────────┘    └──────────┘    └────────────────┘   │
└──────────────────────────────────────────────────────────────────────────┘
```

### 分层职责

| 层 | 技术栈 | 核心职责 | 入口 |
|---|---|---|---|
| AI 研判 | Python + Claude API | 威胁研判、跨索引关联、报告生成 | `bigdata_sec/agent/llm_agent.py` |
| 后端调度 | Java + Spring Boot 3.2 | REST API、任务编排、状态机、超时、幂等 | `bigdata-sec-api:8080` |
| 大数据计算 | Scala + Spark 3.5 | Pipeline 编排、日志读取/标准化/规则匹配 | `LogMiningJob.main()` |
| 检索存储 | ES 8.11 + HDFS 3.x | 安全日志存储、增量挖掘、证据压缩 | `DeltaMiningExecutor` |
| 持久化数据 | PostgreSQL 16 | 任务配置/执行/报告/幂等/审计 | `Flyway V1-V5` |
| 可观测性 | Micrometer + Prom/Grafana | 指标采集、可视化、告警 | `:9090 / :3000` |

---

## 2. 层详解

### 2.1 持久化数据层 — PostgreSQL

管理全部业务持久化状态，通过 Flyway 5 次递增迁移管理 DDL。

#### 表结构

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         PostgreSQL 16                                    │
│                                                                          │
│  task_config                          task_execution                     │
│  ┌─────────────────────────────────┐  ┌──────────────────────────────┐  │
│  │ id              BIGSERIAL  PK   │  │ id              BIGSERIAL PK │  │
│  │ task_name       VARCHAR(128)    │  │ task_config_id  BIGINT  FK   │  │
│  │ task_type       VARCHAR(32)     │  │ status          task_status  │  │
│  │ params          JSONB           │  │ pipeline_id     VARCHAR(64)  │  │
│  │ cron_expr       VARCHAR(64)     │  │ es_delta_cursor TIMESTAMPTZ  │  │
│  │ enabled         BOOLEAN         │  │ es_query_params JSONB        │  │
│  │ created_by      VARCHAR(64)     │  │ error_message   TEXT         │  │
│  │ created_at      TIMESTAMPTZ     │  │ resource_usage  JSONB        │  │
│  │ updated_at      TIMESTAMPTZ     │  │ started_at      TIMESTAMPTZ  │  │
│  └─────────────────────────────────┘  │ finished_at     TIMESTAMPTZ  │  │
│                                        │ created_at      TIMESTAMPTZ  │  │
│  analysis_report                       └──────────────────────────────┘  │
│  ┌─────────────────────────────────┐                                     │
│  │ id              BIGSERIAL  PK   │  audit_log                          │
│  │ task_execution_id BIGINT  FK    │  ┌──────────────────────────────┐  │
│  │ report_type     VARCHAR(32)     │  │ id              BIGSERIAL PK │  │
│  │ title           VARCHAR(256)    │  │ user_id         VARCHAR(64)  │  │
│  │ summary         TEXT            │  │ action          VARCHAR(64)  │  │
│  │ threat_level    VARCHAR(16)     │  │ target_type     VARCHAR(32)  │  │
│  │ evidence_path   VARCHAR(512)    │  │ target_id       BIGINT       │  │
│  │ raw_result      JSONB           │  │ detail          JSONB        │  │
│  │ created_at      TIMESTAMPTZ     │  │ ip_address      INET         │  │
│  └─────────────────────────────────┘  │ created_at      TIMESTAMPTZ  │  │
│                                        └──────────────────────────────┘  │
│  task_idempotency                                                        │
│  ┌─────────────────────────────────┐                                     │
│  │ idempotency_key VARCHAR(64) PK  │                                     │
│  │ task_config_id  BIGINT          │                                     │
│  │ created_at      TIMESTAMPTZ     │                                     │
│  └─────────────────────────────────┘                                     │
└─────────────────────────────────────────────────────────────────────────┘
```

#### 枚举类型

`task_status` 枚举 (`bigdata-sec-service/.../TaskState.java:6-17`):

```
PENDING → QUEUED → RUNNING → AI_PENDING → PENDING_MANUAL_REVIEW → SUCCESS/FAILED
                    ↘_______ CANCELLED ___________________________↗
```

状态机编译时校验：`TRANSITIONS` Map 精确枚举所有合法跃迁，非法调用抛 `IllegalArgumentException`。

#### 关键字段说明

| 字段 | 所属表 | 说明 |
|---|---|---|
| `es_delta_cursor` | task_execution | D5: 增量挖掘游标，记录上次成功扫到的最大 `@timestamp` |
| `es_query_params` | task_execution | 每次执行的 ES 查询参数 (JSONB)，支持运行时调参 |
| `pipeline_id` | task_execution | Spark Pipeline 的 YARN application ID，用于 Kill |
| `raw_result` | analysis_report | LLM 返回的原始 JSON (THREAT_SUMMARY 等字段) |
| `cron_expr` | task_config | 可选定时调度表达式 (Quartz 格式) |

#### Flyway 迁移

| 文件 | 说明 |
|---|---|
| `V1__task_config.sql` | task_config 表 |
| `V2__task_execution.sql` | task_execution 表 + task_status 枚举类型 |
| `V3__analysis_report.sql` | analysis_report 表 (含 JSONB raw_result) |
| `V4__audit_log.sql` | audit_log 表 (含 INET IP 类型) |
| `V5__task_idempotency.sql` | task_idempotency 表 (24h TTL) |

---

### 2.2 检索存储层 — Elasticsearch + HDFS

#### ES 安全索引体系

4 类索引模板，共用 ILM 策略 `security-lifecycle`:

| 索引前缀 | 别名 | 分片 | 字段数 | 核心字段 |
|---|---|---|---|---|
| `sec-host-*` | sec-host | 3 | 12 | hostname, process_name/pid, file_path/hash, user_name |
| `sec-network-*` | sec-network | 5 | 12 | src_ip, dst_ip, protocol, action, bytes_sent/recv |
| `sec-app-*` | sec-app | 3 | 12 | app_name, http_method/path, status, response_time_ms |
| `sec-audit-*` | sec-audit | 3 | 10 | action, target_type/id, source_ip, result |

每个索引模板使用以下设置 (`bigdata-sec-es/mappings/`):
- `refresh_interval: 30s` — 批量写入优化
- `index.lifecycle.rollover_alias` — 指向写别名
- `raw_log: { type: text, index: false }` — 保留原始日志但不建索引

#### ILM 生命周期策略

`bigdata-sec-es/ilm/security-lifecycle.json`:

```
Hot (0ms) ──────────────────────────────────────────────▶ Warm (30d)
  │                                                         │
  │ rollover: max_size=50gb | max_age=1d                    │ forcemerge → 1 segment
  │ priority=100                                             │ shrink → 1 shard
  │                                                          │ allocate → data_warm
  └──────────────────────────────────────────────────────────┘ priority=50
                                                               │
                                                               ▼
                                                            Delete (180d)
                                                              │
                                                              │ delete
                                                              ▼
                                                            (已删除)
```

#### Delta 增量挖掘

`DeltaMiningExecutor` (`bigdata-sec-common/.../DeltaMiningExecutor.java`) 实现**差集增量挖掘**：

```
第一次执行: since = EPOCH → 全量扫描
第二次执行: since = 上次 finished_at → 仅扫描新增日志
```

技术实现:
1. **PIT (Point-in-Time)** — `esClient.openPointInTime(keepAlive=5m)` 固定数据快照
2. **search_after** — 分页滚动，每批 5000 条，避免 10k 深度分页限制 (D6)
3. **DeltaMiningTracker** — PostgreSQL `task_execution.es_delta_cursor` 持久化游标 (D5)
4. **Circuit Breaker** — Resilience4j 断路器保护 ES 调用 (D7):
   - 50% 失败率阈值 / 20 次滑动窗口 / 30s 熔断时长 / 3 次半开探活
5. **有界线程池** — 4 core / 8 max / 100 backlog / CallerRunsPolicy

#### 证据压缩

`EvidenceBundleCompressor` (`bigdata-sec-common/.../EvidenceBundleCompressor.java`):
- **输入**: `List<Map<String, Object>>` (ES 原始命中)
- **输出**: `evidence_{taskId}_{indexType}_{date}.jsonl.gz`
- **过滤**: `EvidenceFieldFilter` 只保留 13 个核心字段 (抛弃 raw_log、message 等)
- **去重**: 基于 `raw_log`/`message` 内容的 `Objects.hash()` Set 去重
- **压缩比预估**: `estimateCompressionRatio()` 过滤前后大小比值

#### HDFS 路径约定

`HdfsPathBuilder` (`bigdata-sec-spark/.../HdfsPathBuilder.scala`):

| 用途 | 路径模式 | 示例 |
|---|---|---|
| 挖掘结果 | `{basePath}/mining/{yyyy/MM/dd}/task_{id}/{type}/` | `/data/sec/mining/2026/07/10/task_1/host/` |
| 证据包 | `{basePath}/evidence/{yyyy/MM/dd}/task_{id}/{type}/` | `/data/sec/evidence/2026/07/10/task_1/host/` |
| 中间结果 | `{basePath}/intermediate/{yyyy/MM/dd}/task_{id}/{stage}/` | `/data/sec/intermediate/2026/07/10/task_1/log-ingest/` |

---

### 2.3 大数据计算层 — Spark Pipeline

#### 任务入口

`LogMiningJob` (`bigdata-sec-spark/.../jobs/LogMiningJob.scala`):

```
用法: LogMiningJob --taskId <id> --indexType <type> [--sourcePath <path>] [--basePath <path>] [--master <url>]

参数:
  --taskId             必填  任务配置 ID
  --indexType          必填  索引类型 (host/network/app/audit)
  --sourcePath         可选  本地/ES 数据源路径
  --basePath           可选  HDFS 基础路径 (默认 /data/sec)
  --shufflePartitions  可选  Spark shuffle 分区数 (默认 200)
  --master             可选  Spark master URL (默认 yarn)
```

#### Pipeline 编排

`PipelineOrchestrator` (`bigdata-sec-spark/.../pipeline/PipelineOrchestrator.scala`) 实现**阶段式编排引擎**:

```
PipelineContext
├── spark: SparkSession
├── taskId: Long
├── indexType: String
├── basePath: String
├── params: Map[String, String]
├── stageIndex: Int
└── stagePath(stageName): String     → HDFS checkpoint path

PipelineConfig
├── stages: List[PipelineStage]      → 依次执行的 stage
├── onFailure: FailurePolicy         → AbortOnFailure | RetryOnFailure | SkipOnFailure
├── onZeroRows: ZeroRowPolicy        → AbortOnZeroRows | WarnOnZeroRows | SkipOnZeroRows
└── checkpointEnabled: Boolean       → 每 stage 写 checkpoint
```

#### 内置 Stage

| Stage | 类 | 说明 |
|---|---|---|
| 1. LogIngestStage | `DefaultStages.scala:6` | 按格式读入 JSON/Parquet，自动检测文件扩展名 |
| 2. FieldNormalizeStage | `DefaultStages.scala:29` | 字段重命名映射 (timestamp→@timestamp 等) |
| 3. RuleMatchStage | `DefaultStages.scala:59` | 过滤 `risk_level IS NOT NULL` 的行 |

**扩展 Stage**: 新增 stage 只需实现 `PipelineStage` trait:

```scala
trait PipelineStage {
  def name: String
  def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult
  def maxRetries: Int = 3
  def checkpointable: Boolean = true
}
```

#### 重试策略

每个 Stage 最多重试 3 次，退避间隔 `[1s, 5s, 15s]` (硬编码于 PipelineOrchestrator 第 63 行)。

#### 零行检测 (D4)

每个 Stage 执行后检查输出行数:
- `AbortOnZeroRows` — 立即终止 Pipeline，返回错误
- `WarnOnZeroRows` — 日志警告但继续
- `SkipOnZeroRows` — 静默跳过

#### Checkpoint

每 Stage 完成自动写 Parquet 到 HDFS `{basePath}/intermediate/.../{stageName}/`。可用于失败恢复。

#### AQE 优化配置

`deploy/conf/spark-defaults.conf`:

```properties
# 资源
spark.executor.instances=8
spark.executor.cores=4
spark.executor.memory=8g
spark.driver.memory=4g

# AQE
spark.sql.adaptive.enabled=true
spark.sql.adaptive.skewJoin.enabled=true
spark.sql.adaptive.coalescePartitions.enabled=true
spark.sql.adaptive.advisoryPartitionSizeInBytes=64m

# 压缩 & 序列化
spark.io.compression.codec=snappy
spark.serializer=org.apache.spark.serializer.KryoSerializer

# Shuffle
spark.sql.shuffle.partitions=200
spark.shuffle.file.buffer=64k
spark.reducer.maxSizeInFlight=96m
spark.memory.fraction=0.75
```

#### 本地开发模式

`deploy/bin/run-spark-local.sh` — Java 17+ `java -cp` 直接运行：

```
流程:
1. mvn dependency:build-classpath -DincludeScope=runtime  → 生成 classpath
2. java --add-exports ... -cp "$CLASSPATH" LogMiningJob --master local[1] "${ARGS[@]}"

关键技术细节:
- --master 未提供时自动注入 local[1] (脚本第 10-18 行)
- 使用 runtime scope 避免 parquet-jackson 依赖缺失
- POM 显式引入 jackson-core:2.15.2 解决 StreamReadConstraints NoClassDefFoundError
```

---

### 2.4 后端服务调度层 — Spring Boot

#### 模块依赖

```
bigdata-sec-api (入口, :8080)
  └── bigdata-sec-service (业务逻辑)
       ├── bigdata-sec-common (ES 客户端/证据压缩/增量挖掘)
       └── bigdata-sec-dal (Flyway 迁移)
```

#### REST API 端点

| 方法 | 路径 | Controller 方法 | 说明 |
|---|---|---|---|
| POST | `/api/v1/tasks` | `TaskController.createTask` | 创建任务 (支持幂等 Key) |
| POST | `/api/v1/tasks/{id}/start` | `TaskController.startTask` | 异步启动执行 |
| POST | `/api/v1/tasks/{id}/cancel` | `TaskController.cancelTask` | 取消 (Kill Spark + 更新状态) |
| GET | `/api/v1/tasks/{id}` | `TaskController.getTask` | 查询任务详情 |
| GET | `/api/v1/tasks` | `TaskController.listTasks` | 分页列表 (page/size) |
| GET | `/api/v1/reports` | `ReportController.listReports` | 报告列表 (可选按 taskId 过滤) |
| GET | `/api/v1/reports/{id}` | `ReportController.getReport` | 报告详情 |
| POST | `/api/v1/tasks/{id}/review` | pending | 人工审核通过 |
| POST | `/api/v1/tasks/{id}/reject` | pending | 人工审核驳回 |

#### IdempotencyInterceptor

`bigdata-sec-api/.../IdempotencyInterceptor.java` (D8):

```
请求头: Idempotency-Key: <uuid>
流程:
1. preHandle 拦截所有 POST 请求
2. 查询 task_idempotency 表
3. 存在 → 200 {"id": 已有ID} 拦截 (不进入 Controller)
4. 不存在 → 放行 → Controller 插入记录 (INSERT ... ON CONFLICT DO NOTHING)
```

#### TaskOrchestrator

`bigdata-sec-service/.../TaskOrchestrator.java`:

```
@Async("taskExecutor")  →  4 core / 8 max / 100 queue
executeTask(taskConfigId):
  1. 创建 task_execution 记录 (QUEUED → RUNNING)
  2. 调用 DeltaMiningExecutor ES 增量挖掘
  3. 提交 Spark Pipeline (spark-submit / 本地 java -cp)
  4. 更新状态 AI_PENDING / SUCCESS / FAILED
  5. Python AI 研判回调

cancelTask(taskExecutionId, pipelineId):
  1. SparkJobKiller.killByAppId(pipelineId)  →  YARN REST PUT /state KILLED
  2. UPDATE task_execution SET status = 'CANCELLED'
```

#### TaskTimeoutWatcher

`bigdata-sec-service/.../TaskTimeoutWatcher.java` (D9):

```
@PostConstruct → 每 5 分钟执行 checkTimeouts()
  ├── RUNNING > 2h       → UPDATE SET status='FAILED', error_message='Timed out in RUNNING'
  └── AI_PENDING > 30min → UPDATE SET status='FAILED', error_message='Timed out in AI_PENDING'
```

#### SparkJobKiller

`bigdata-sec-service/.../SparkJobKiller.java` (D10):

```
killByAppId(appId):
  PUT {yarn.rm.url}/ws/v1/cluster/apps/{appId}/state
  Body: {"state": "KILLED"}
  
  本地模式下 (rmUrl 为空): log.warn 但不报错
```

#### EsIndexManager

`bigdata-sec-common/.../EsIndexManager.java`:

```
applyIndexTemplate(name, mappingJson)     → PUT /_index_template/{name}
applyIlmPolicy(name, policyJson)           → PUT /_ilm/policy/{name}
bootstrapIndex(alias)                      → CREATE {alias}-000001 + 写别名
rollover(alias)                            → POST /{alias}/_rollover (max_size=50gb / max_age=1d)
```

#### 应用配置

`bigdata-sec-api/src/main/resources/application.yml`:

```yaml
server.port: 8080
spring.datasource.url: ${POSTGRES_URL:jdbc:postgresql://localhost:5432/bigdata_sec}
elasticsearch.hosts: ${ES_HOSTS:http://localhost:9200}
task.async.core-pool-size: 4
task.async.max-pool-size: 8
task.async.queue-capacity: 100
```

---

### 2.5 AI 研判应用层 — Python Agent

#### 模块结构

```
bigdata-sec-python/bigdata_sec/
├── agent/
│   ├── __init__.py
│   ├── models.py           # SecurityEvent / StructuredInput / TruncationStats
│   ├── llm_agent.py        # LLMAgent — Claude API 调用
│   └── analyzer.py         # CrossIndexCorrelator + AnalysisResultChecker
├── preprocessing/
│   ├── __init__.py
│   └── log_normalizer.py   # 日志规范化 (JSON/Syslog/Nginx)
├── rules/
│   ├── __init__.py
│   └── threat_rules.py     # (待实现)
├── report/
│   ├── __init__.py
│   ├── report_generator.py # ReportGenerator — 报告生成
│   └── templates/
│       └── markdown_template.py  # Markdown 模板渲染
```

#### LLMAgent

`bigdata_sec/agent/llm_agent.py` — Claude API 封装：

```
LLMAgent(api_key, model="claude-sonnet-4-20250514")
  analyze_threats(structured_input) → dict
    1. _build_prompt() — 将 SecurityEvent 列表格式化为 prompt
    2. 最多 3 次重试 (退避 1s/4s/15s)
    3. _parse_response() — 正则分割 5 个字段
    4. 全部失败 → {"error": ..., "fallback": True, "requires_manual_review": True}
```

Prompt 格式:
```
You are a SOC security analyst. Analyze the following security events.
Task ID: {task_id}
Index Type: {index_type}
Time Range: {start} to {end}
Total Events: {total}

Events:
- [2026-07-10T10:00:00Z] srv01 | LOGIN | risk=MEDIUM | src=10.0.0.1 dst= user=admin

Provide:
1. THREAT_SUMMARY
2. ATTACK_CHAIN
3. RISK_ASSESSMENT
4. AFFECTED_ASSETS
5. RECOMMENDATIONS
```

#### CrossIndexCorrelator

`bigdata_sec/agent/analyzer.py` — 跨索引威胁关联：

```
correlate(events_by_index: Dict[str, List[SecurityEvent]]) → {
  "by_ip":   { src_ip: [{index, timestamp, event_type}, ...], ...},
  "by_user": { user_name: [{index, timestamp, event_type}, ...], ...},
  "timeline": [{index, timestamp, device, event, risk}, ...]  # 按时间排序
}
```

#### AnalysisResultChecker

`bigdata_sec/agent/analyzer.py` — 研判结果检查：

```
requires_review(analysis_result) → bool
  - fallback=True  → True
  - RISK_ASSESSMENT 含 "CRITICAL" → True (D13)
  - 否则 → False

get_task_state(analysis_result) → "PENDING_MANUAL_REVIEW" | "SUCCESS"
```

#### ReportGenerator

`bigdata_sec/report/report_generator.py` — 报告生成：

```
generate(analysis_result, task_info) → dict
  映射 THREAT_SUMMARY/ATTACK_CHAIN/RISK_ASSESSMENT/AFFECTED_ASSETS/RECOMMENDATIONS

to_markdown(report) → str   # 模板渲染
to_json(report) → str       # JSON 序列化
```

#### LogNormalizer

`bigdata_sec/preprocessing/log_normalizer.py` — 多格式日志规范化：

| 格式 | 识别方式 | 解析结果 |
|---|---|---|
| JSON | 以 `{` 开头 | `_flatten()` 递归展开嵌套字段 |
| Syslog | 正则 `<pri>Date Host App[pid]: msg` | 提取 application/pid/priority |
| Nginx | 标准 combined 格式 | 提取 status/bytes/referer/ua |
| 未知 | fallback | 仅保留原始字段 |

**严重度映射**: CRITICAL=5, ERROR=4, WARNING=3, INFO=2, DEBUG=1, TRACE=0

---

### 2.6 可观测性 — Prometheus + Grafana

#### Micrometer 指标

系统通过 `TaskMetrics` 暴露以下指标 (路径 `/actuator/prometheus`):

| 指标名 | 类型 | 说明 |
|---|---|---|
| `sec_task_created_total` | Counter | 任务创建总数 |
| `sec_task_success_total` | Counter | 成功任务总数 |
| `sec_task_failed_total` | Counter | 失败任务总数 |
| `sec_task_running` | Gauge | 当前运行中任务数 |
| `sec_task_duration_seconds` | Histogram | 任务执行时长分布 |

#### Prometheus 采集配置

`deploy/prometheus/prometheus.yml`:

| Job | 目标 | 路径 |
|---|---|---|
| `bigdata-sec` | `localhost:8080` | `/actuator/prometheus` |
| `spark` | `localhost:4040` | `/metrics/executors/prometheus` |

#### 告警规则

`deploy/prometheus/alert-rules.yml`:

| 规则 | 表达式 | 严重度 |
|---|---|---|
| TaskFailureRateHigh | `rate(sec_task_failed_total[5m]) > 0.1` | critical |
| TaskStuckRunning | `running > 0 AND duration_max > 7200s` | warning |

#### Grafana 面板

`deploy/grafana/dashboards/task-overview.json`:

| 面板 | 类型 | 指标 |
|---|---|---|
| Task Creation Rate | TimeSeries | `sec.task.created` |
| Task Success/Fail Rate | TimeSeries | `sec.task.success` / `sec.task.failed` |
| Running Tasks | Stat | `sec.task.running` |
| Task Duration P99 | TimeSeries | `sec.task.duration.percentile` |

#### Docker Compose 基础设施

`docker/docker-compose.yml`:

| 服务 | 镜像 | 端口 | 存储 |
|---|---|---|---|
| postgres | postgres:16-alpine | 5432 | pgdata volume |
| elasticsearch | elasticsearch:8.11.0 | 9200/9300 | esdata volume |
| prometheus | prom/prometheus:v2.45.0 | 9090 | config bind mount |
| grafana | grafana/grafana:10.2.0 | 3000 | provisioned dashboards |

---

## 3. 核心数据流

### 3.1 端到端任务流程

```
[用户/外部系统]
     │
     │ POST /api/v1/tasks  {"task_name": "...", "task_type": "host", ...}
     │
     ▼
[IdempotencyInterceptor] ── 检查 Idempotency-Key 是否已存在
     │
     │ (新任务)
     ▼
[TaskController.createTask]
     │
     │ 1. INSERT task_config + task_idempotency
     │ 2. POST /api/v1/tasks/{id}/start
     │
     ▼
[TaskOrchestrator.executeTask (Async)]
     │
     │ 1. INSERT task_execution (status=QUEUED → RUNNING)
     │ 2. DeltaMiningExecutor.executeDeltaMine()
     │    ├── PIT open → search_after scroll → PIT close
     │    └── DeltaMiningTracker.recordRun(cursor)
     │
     ▼
[Spark Pipeline (spark-submit / local)]
     │
     │ LogIngestStage → FieldNormalizeStage → RuleMatchStage
     │ Checkpoint 每 stage → HDFS parquet
     │
     ▼
[结果处理]
     │
     │ 1. EvidenceBundleCompressor.compressToJsonLines()
     │ 2. 写 HDFS：/evidence/.../ + /mining/.../
     │ 3. UPDATE task_execution status=AI_PENDING
     │
     ▼
[Python AI 研判]
     │
     │ 1. CrossIndexCorrelator.correlate()
     │ 2. LLMAgent.analyze_threats(StructuredInput)
     │ 3. AnalysisResultChecker.requires_review()
     │ 4. ReportGenerator.generate()
     │ 5. INSERT analysis_report
     │
     ▼
[终态]
     │
     ├── SUCCESS                 (AI 研判通过, 无 CRITICAL)
     ├── PENDING_MANUAL_REVIEW   (LLM 降级 或 CRITICAL 威胁)
     │     │
     │     │ POST /api/v1/tasks/{id}/review → SUCCESS
     │     │ POST /api/v1/tasks/{id}/reject → FAILED
     │
     ├── FAILED                  (执行出错 / 超时)
     └── CANCELLED               (用户取消)
```

### 3.2 Delta 增量挖掘流程

```
[DeltaMiningExecutor.executeDeltaMine(index, taskConfigId, taskExecutionId)]
     │
     │ CircuitBreaker 保护
     ▼
[DeltaMiningTracker.getLastRun(index, taskConfigId)]
     │
     │ SELECT es_delta_cursor FROM task_execution
     │ WHERE task_config_id=? AND status='SUCCESS' ORDER BY finished_at DESC LIMIT 1
     │
     ├── null → since = EPOCH (全量)
     └── ts   → since = ts    (增量)
     │
     ▼
[ES PIT Open]  keepAlive=5m → pitId
     │
     ▼
[滚动查询 search_after]
     │
     │ SearchRequest:
     │   PIT id={pitId}
     │   range @timestamp >= {since}
     │   sort @timestamp ASC
     │   size=5000
     │
     ├── 有结果 → search_after = 最后一条的 sort → 继续
     └── 空结果 → 退出循环
     │
     ▼
[ES PIT Close]
     │
     ▼
[DeltaMiningTracker.recordRun(taskExecutionId, now)]
     │ UPDATE task_execution SET es_delta_cursor=? WHERE id=?
     │
     ▼
[返回 List<Object> allHits]
```

### 3.3 AI 研判流程

```
[Spark Pipeline 完成]
     │
     ▼
[Python AI Service (外部进程/回调)]
     │
     │ 读取 ES / HDFS 证据
     │
     ▼
[SecurityEvent 构建]
     │
     │ Normalizer.normalize_log(raw_message, source_type)
     │   ├── JSON  → _flatten() + severity 映射
     │   ├── Syslog → 正则提取 application/pid/priority
     │   ├── Nginx  → 正则提取 status/bytes/referer/ua
     │   └── 未知 → 原样保留
     │
     ▼
[StructuredInput 组装]
     │
     │ task_id, index_type, time_range, total_events
     │ events: List[SecurityEvent]
     │ truncation_stats: 截断统计 (D11)
     │
     ▼
[CrossIndexCorrelator.correlate()]
     │
     │ by_ip → { src_ip: 事件列表 }
     │ by_user → { user_name: 事件列表 }
     │ timeline → 全量事件按时间排序
     │
     ▼
[LLMAgent.analyze_threats()]
     │
     │ 最多 3 次尝试 (退避 1s/4s/15s)
     │
     ├── 成功 → _parse_response() → {THREAT_SUMMARY, ..., RECOMMENDATIONS}
     │
     └── 失败 → {"error": "...", "fallback": true, "requires_manual_review": true}
     │
     ▼
[AnalysisResultChecker]
     │
     │ requires_review? → fallback=true OR RISK_ASSESSMENT="CRITICAL"
     │
     ├── True  → PENDING_MANUAL_REVIEW
     └── False → SUCCESS
     │
     ▼
[ReportGenerator]
     │
     │ generate() → dict
     │ to_markdown() → 安全报告 (Markdown)
     │ to_json() → JSON 序列化
     │
     ▼
[INSERT analysis_report → DB]
```

---

## 4. 任务状态机

```
┌─────────────────────────────────────────────────────────────────────────┐
│                        任务状态跃迁图                                     │
│                                                                          │
│     [*]                                                                  │
│      │                                                                   │
│      │ 创建任务                                                          │
│      ▼                                                                   │
│  ┌─────────┐                                                            │
│  │ PENDING │ ────────────────────────────────────────▶ ┌──────────┐     │
│  └────┬────┘                                           │CANCELLED │     │
│       │                                                 └──────────┘     │
│       │ 提交队列                                           ▲            │
│       ▼                                                   │            │
│  ┌─────────┐                                              │            │
│  │ QUEUED  │ ──────────────────────────────────────────────┘            │
│  └────┬────┘                                                            │
│       │                                                                 │
│       │ 开始执行                                                        │
│       ▼                                                                 │
│  ┌─────────┐      ───── 无 AI 研判 ────▶ ┌─────────┐                  │
│  │ RUNNING │                              │ SUCCESS │                  │
│  └────┬────┘                              └─────────┘                  │
│       │                                                                 │
│       │ 计算完成, 待 AI 研判                                             │
│       ├────────────────────▶ ┌────────────┐                             │
│       │                      │ AI_PENDING │                             │
│       │                      └──────┬─────┘                             │
│       │                             │                                   │
│       │               ┌─────────────┼─────────────┐                    │
│       │               │             │             │                    │
│       │          LLM 可用   含 CRITICAL     LLM 降级                    │
│       │          & 无风险     │              │                         │
│       │               │             │             │                    │
│       │               ▼             ▼             ▼                    │
│       │          ┌─────────┐ ┌──────────────────┐                     │
│       │          │ SUCCESS │ │PENDING_MANUAL    │                     │
│       │          └─────────┘ │    _REVIEW       │                     │
│       │                      └────────┬─────────┘                     │
│       │                               │                               │
│       │                        ┌──────┼──────┐                        │
│       │                        │             │                        │
│       │                   人工确认        人工驳回                      │
│       │                        │             │                        │
│       │                        ▼             ▼                        │
│       │                   ┌─────────┐  ┌─────────┐                   │
│       │                   │ SUCCESS │  │ FAILED  │                   │
│       │                   └─────────┘  └─────────┘                   │
│       │                                                               │
│       │ 执行出错 ──────────────────────▶ ┌─────────┐                  │
│       ├─────────────────────────────────▶ │ FAILED  │                  │
│       │                                   └─────────┘                  │
│       │ 超时 (2h) ───────────────────────▶ ┌─────────┐                 │
│       ├───────────────────────────────────▶ │ FAILED  │                 │
│       │                                     └─────────┘                 │
│       │ 用户取消 ───────────────────────▶ ┌──────────┐                │
│       └───────────────────────────────────▶ │CANCELLED │                │
│                                            └──────────┘                │
└─────────────────────────────────────────────────────────────────────────┘
```

### 状态跃迁规则 (代码级别)

编译时在 `TaskState.java:9-18` 用 `Map<TaskState, Set<TaskState>>` 严格定义:

```java
PENDING               → {QUEUED, CANCELLED}
QUEUED                → {RUNNING, CANCELLED}
RUNNING               → {AI_PENDING, PENDING_MANUAL_REVIEW, SUCCESS, FAILED, CANCELLED}
AI_PENDING            → {PENDING_MANUAL_REVIEW, SUCCESS, FAILED}
PENDING_MANUAL_REVIEW → {SUCCESS, FAILED}
SUCCESS / FAILED / CANCELLED → {}  // 终态
```

### 超时策略

| 状态 | 超时时间 | 超时后状态 | 实现组件 |
|---|---|---|---|
| RUNNING | 2h | FAILED + "Timed out in RUNNING state" | TaskTimeoutWatcher (5min 轮询) |
| AI_PENDING | 30min | FAILED + "Timed out in AI_PENDING state" | TaskTimeoutWatcher (5min 轮询) |

### 取消流程

```
User → POST /api/v1/tasks/{id}/cancel
  │
  ├── 查 task_execution WHERE task_config_id=? AND (RUNNING|QUEUED)
  ├── SparkJobKiller.killByAppId(pipelineId)  →  YARN REST KILL
  └── UPDATE task_execution SET status='CANCELLED', finished_at=now()
```

---

## 5. 关键设计决策

| ID | 决策 | 方案 | 论据 | 涉及文件 |
|---|---|---|---|---|
| D1 | 数据库迁移 | Flyway 版本化迁移 | DDL 可追踪可回滚，与 Spring Boot 原生集成 | `bigdata-sec-dal/.../V1*.sql` ~ `V5*.sql` |
| D2 | ES 索引生命周期 | ILM: hot→warm→delete | 自动管理索引轮换，避免手动维护 | `bigdata-sec-es/ilm/security-lifecycle.json` |
| D3 | 密钥管理 | .env 环境变量 | 不提交仓库，支持多环境注入 | 根目录 `.env` |
| D4 | 零行检测 | 可配置策略 (Abort/Warn/Skip) | 不同场景要求不同：生产严格，开发容忍 | `PipelineOrchestrator.scala:27-39` |
| D5 | Delta 游标持久化 | PostgreSQL 存储 | 重启不丢失，可审计查询 | `DeltaMiningTracker.java:19-35` |
| D6 | ES 深度分页 | PIT + search_after | 突破 10k 限制，保持一致性快照 | `DeltaMiningExecutor.java:55-81` |
| D7 | ES 调用保护 | Resilience4j Circuit Breaker | 50% 熔断阈值 + 有界线程池，防雪崩 | `DeltaMiningExecutor.java:32-39` |
| D8 | 幂等性 | Idempotency-Key Header | 24h 窗口内重复请求返回已有 ID | `IdempotencyInterceptor.java` |
| D9 | 超时机制 | 定时轮询 + SQL UPDATE | 无额外中间件, 5min 检测粒度够用 | `TaskTimeoutWatcher.java:33-48` |
| D10 | Spark Cancel | YARN REST API KILL | 无需额外工具，原生 REST 接口 | `SparkJobKiller.java:19-38` |
| D11 | 截断审计 | 记录高风险丢失数 | 满足合规要求，可追溯 | `models.py TruncationStats` |
| D12 | LLM 降级 | 3 次重试 → PENDING_MANUAL_REVIEW | 不因 LLM 不可用阻塞任务完成 | `LLMAgent.java:29-54` |
| D13 | CRITICAL 门禁 | AI 检测到 CRITICAL 自动挂起 | 高风险必须有人确认才能发布 | `AnalysisResultChecker.java:41-46` |
| D14 | 本地开发 | Spark local[*] 模式 | 无需 YARN/HDFS 即可开发调试 | `run-spark-local.sh` |
| D15 | 可观测性 | Micrometer + Prometheus + Grafana | 统一指标接口 + 丰富可视化 + 告警 | `application.yml`, `prometheus.yml` |

---

## 6. 模块间通信协议

### 6.1 端口映射

| 服务 | 协议 | 端口 | 安全 |
|---|---|---|---|
| Spring Boot API | HTTP | 8080 | Idempotency-Key header |
| PostgreSQL | pg wire | 5432 | 密码认证 |
| Elasticsearch | HTTP REST | 9200 | 本地禁用 xpack |
| Prometheus | HTTP | 9090 | — |
| Grafana | HTTP | 3000 | admin/admin |
| Spark UI (dev) | HTTP | 4040 | — |

### 6.2 层间 API 契约

```
Spring Boot API → DeltaMiningExecutor (进程内):
  输入: index, taskConfigId, taskExecutionId
  输出: List<Object> (ES hit sources)
  异常: RuntimeException("ES delta mining failed")

Spring Boot API → Spark Pipeline (进程外):
  提交: 由具体实现决定 (YARN REST / java -cp)
  输入: CLI args (--taskId, --indexType, --sourcePath, --basePath)
  输出: exit code (0=成功, 2=执行错误)
  状态回写: pipeline 自行 UPDATE task_execution

Spring Boot API → Python AI (进程外):
  提交: Python 侧 polling 数据库 / REST 回调
  输入: StructuredInput (events, correlations, time_range)
  输出: analysis_report (JSONB raw_result + 状态更新)

Python AI → Spring Boot API:
  回调: 由 Python 侧发起 HTTP 请求更新状态
  输出: POST /api/v1/tasks/{id}/status 更新 AI_PENDING → SUCCESS|FAILED
```

### 6.3 数据格式规范

**时间格式**: 全局使用 ISO 8601 UTC (`@timestamp` 字段)，格式 `yyyy-MM-dd'T'HH:mm:ss'Z'`。

**JSONB 字段**: PostgreSQL 使用 JSONB 存储弹性结构，支持运行时查询。

**Parquet 格式**: 所有 HDFS 中间结果/最终结果使用 Parquet + Snappy 压缩。

---

## 7. 部署架构

### 7.1 开发环境 (Docker Compose)

```
┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐
│  PostgreSQL   │  │Elasticsearch │  │  Prometheus   │  │   Grafana    │
│  :5432        │  │  :9200       │  │  :9090        │  │  :3000       │
│  bigdata_sec  │  │  sec-* indices│  │  scrape :8080 │  │  dashboards  │
└──────────────┘  └──────────────┘  └──────────────┘  └──────────────┘

┌──────────────┐  ┌──────────────┐  ┌──────────────┐
│  Spring Boot  │  │   Spark      │  │  Python AI   │
│  :8080        │  │  local[*]    │  │  (进程外)     │
└──────────────┘  └──────────────┘  └──────────────┘
```

启动命令:
```bash
# 基础服务
docker compose -f docker/docker-compose.yml up -d postgres prometheus grafana

# 入口
mvn spring-boot:run -pl bigdata-sec-api

# Spark
bash deploy/bin/run-spark-local.sh --taskId 1 --indexType host

# AI
cd bigdata-sec-python && python -m bigdata_sec.agent
```

### 7.2 生产环境 (YARN)

```
┌─────────┐  ┌─────────┐  ┌─────────┐  ┌─────────┐  ┌─────────┐  ┌─────────┐
│  Nginx   │  │  API    │  │  YARN   │  │  HDFS   │  │  ES     │  │  PG     │
│  LB      │→│  Pods   │→│  NM     │  │  NN/DN  │  │  Nodes  │  │  Master │
└─────────┘  └─────────┘  └─────────┘  └─────────┘  └─────────┘  └─────────┘
     │            │                               ▲
     │            │  spark-submit --master yarn    │
     │            └───────────────────────────────┘
     │
     │  可选: Python AI 容器
     └─────────────────────────────────────────────┘
```

提交命令:
```bash
bash deploy/bin/submit-spark-job.sh <taskId> <indexType>
```

---

## 8. 项目文件索引

### 持久化数据层 — PostgreSQL

| 文件 | 说明 |
|---|---|
| `bigdata-sec-dal/.../V1__task_config.sql` | 任务配置表 |
| `bigdata-sec-dal/.../V2__task_execution.sql` | 执行记录表 + task_status 枚举 |
| `bigdata-sec-dal/.../V3__analysis_report.sql` | 分析报告表 |
| `bigdata-sec-dal/.../V4__audit_log.sql` | 审计日志表 |
| `bigdata-sec-dal/.../V5__task_idempotency.sql` | 幂等性表 |

### 检索存储层 — ES + HDFS

| 文件 | 说明 |
|---|---|
| `bigdata-sec-es/mappings/host_log.json` | 主机日志索引模板 (12 字段, 3 分片) |
| `bigdata-sec-es/mappings/network_log.json` | 网络日志索引模板 (12 字段, 5 分片) |
| `bigdata-sec-es/mappings/app_log.json` | 应用日志索引模板 (12 字段, 3 分片) |
| `bigdata-sec-es/mappings/audit_log.json` | 审计日志索引模板 (10 字段, 3 分片) |
| `bigdata-sec-es/ilm/security-lifecycle.json` | ILM 策略 (hot 50gb/1d → warm 30d → delete 180d) |
| `deploy/bin/init-es-templates.sh` | ES 模板初始化脚本 |
| `bigdata-sec-common/.../EsIndexManager.java` | ES 索引生命周期管理 |
| `bigdata-sec-common/.../DeltaMiningExecutor.java` | 增量挖掘 + Circuit Breaker |
| `bigdata-sec-common/.../DeltaMiningTracker.java` | 游标持久化 |
| `bigdata-sec-common/.../EvidenceBundleCompressor.java` | 证据压缩 JSONL.GZ |
| `bigdata-sec-common/.../EvidenceFieldFilter.java` | 证据字段过滤 + 去重 |

### 大数据计算层 — Spark Pipeline

| 文件 | 说明 |
|---|---|
| `bigdata-sec-spark/.../jobs/LogMiningJob.scala` | Job 入口 (CLI 参数解析) |
| `bigdata-sec-spark/.../pipeline/PipelineOrchestrator.scala` | Pipeline 编排引擎 (重试/零行/Checkpoint) |
| `bigdata-sec-spark/.../pipeline/DefaultStages.scala` | 3 个内置 Stage (Ingest/Normalize/Match) |
| `bigdata-sec-spark/.../output/HdfsPathBuilder.scala` | HDFS 路径构建 |
| `deploy/bin/run-spark-local.sh` | 本地开发脚本 (Java 17+ direct) |
| `deploy/conf/spark-defaults.conf` | 生产 Spark 调优配置 |
| `bigdata-sec-spark/pom.xml` | Spark + Jackson 依赖管理 |
| `deploy/bin/submit-spark-job.sh` | YARN 模式提交脚本 |

### 后端服务调度层 — Spring Boot

| 文件 | 说明 |
|---|---|
| `bigdata-sec-api/.../controller/TaskController.java` | 9 个 REST 端点 |
| `bigdata-sec-api/.../controller/ReportController.java` | 报告 REST 端点 |
| `bigdata-sec-api/.../config/IdempotencyInterceptor.java` | 幂等性拦截器 (D8) |
| `bigdata-sec-api/.../resources/application.yml` | 应用配置 |
| `bigdata-sec-service/.../TaskOrchestrator.java` | 异步任务编排 (D14) |
| `bigdata-sec-service/.../TaskState.java` | 状态机枚举 (编译时校验) |
| `bigdata-sec-service/.../TaskTimeoutWatcher.java` | 超时监控 (D9) |
| `bigdata-sec-service/.../SparkJobKiller.java` | YARN Kill (D10) |
| `bigdata-sec-service/.../TaskConfigService.java` | 配置 CRUD + 报告查询 |
| `bigdata-sec-service/.../dto/CreateTaskRequest.java` | 创建任务 DTO |

### AI 研判应用层 — Python

| 文件 | 说明 |
|---|---|
| `bigdata_sec/agent/llm_agent.py` | LLM Agent (Claude API) |
| `bigdata_sec/agent/analyzer.py` | 跨索引关联 + 检查器 |
| `bigdata_sec/agent/models.py` | SecurityEvent / StructuredInput |
| `bigdata_sec/preprocessing/log_normalizer.py` | 日志规范化 (JSON/Syslog/Nginx) |
| `bigdata_sec/report/report_generator.py` | 报告生成 |
| `bigdata_sec/report/templates/markdown_template.py` | MD 模板 |

### 可观测性

| 文件 | 说明 |
|---|---|
| `deploy/prometheus/prometheus.yml` | 采集配置 (API + Spark) |
| `deploy/prometheus/alert-rules.yml` | 告警规则 (失败率/卡顿) |
| `deploy/grafana/dashboards/task-overview.json` | Grafana 大盘 |

### 基础设施

| 文件 | 说明 |
|---|---|
| `docker/docker-compose.yml` | 本地开发环境 (PG/ES/Prom/Grafana) |
| `pom.xml` | 根 POM (2 模块聚合) |
| `.env.example` | 环境变量模板 |

### 文档

| 文件 | 说明 |
|---|---|
| `README.md` | 项目概览 + 快速开始 |
| `docs/ARCHITECTURE.md` | **本文** — 整体架构文档 |
| `docs/test-full-link.md` | 全链路测试流程 |
| `diagrams/architecture-overview.mmd` | 架构图 (Mermaid) |
