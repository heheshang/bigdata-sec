# BigData SOC 数据流文档

> 本文档追踪数据从**原始日志**到**最终安全报告**的完整流转路径。

---

## 目录

1. [数据流全景图](#1-数据流全景图)
2. [Phase 1: 日志接入 — 原始日志 → ES](#2-phase-1-日志接入--原始日志--es)
3. [Phase 2: 任务创建 — REST → PostgreSQL](#3-phase-2-任务创建--rest--postgresql)
4. [Phase 3: 增量挖掘 — ES → 内存对象](#4-phase-3-增量挖掘--es--内存对象)
5. [Phase 4: Spark Pipeline — DataFrame 变换](#5-phase-4-spark-pipeline--dataframe-变换)
6. [Phase 5: 证据编排 — DataFrame → HDFS + 报告记录](#6-phase-5-证据编排--dataframe--hdfs--报告记录)
7. [Phase 6: AI 研判 — 证据 → LLM → 报告](#7-phase-6-ai-研判--证据--llm--报告)
8. [Phase 7: 人工审核 — 人工确认 → 终态](#8-phase-7-人工审核--人工确认--终态)
9. [异常流: 超时 / 取消 / 降级](#9-异常流-超时--取消--降级)
10. [完整数据格式变换图谱](#10-完整数据格式变换图谱)

---

## 1. 数据流全景图

```
                    +·····················+
                    ·     真实世界事件      ·
                    · (登录/网络攻击/应用   ·
                    ·  异常/审计操作)       ·
                    +······+··············+
                           │
                           │ Syslog / Nginx / JSON / 自定义格式
                           ▼
┌──────────────────────────────────────────────────────────────────────┐
│ Phase 1: 日志接入                                                      │
│                                                                       │
│  Raw Text ──[log_normalizer.py]──▶ Structured JSON ──[ES Bulk]──▶    │
│                                                                       │
│  + bigdata-sec-python/bigdata_sec/preprocessing/log_normalizer.py    │
│  + 输出: JSON 文档 (14-18 个字段, 含 @timestamp/device_id/risk_level) │
│  + 目标: sec-host-* / sec-network-* / sec-app-* / sec-audit-*        │
└──────────────────────────────────────────────────────────────────────┘
                                                                         │
                              ┌──────────────────┐                      │
                              │  外部系统触发      │                      │
                              │  POST /api/v1/    │                      │
                              │  tasks            │                      │
                              └────────┬─────────┘                      │
                                       │                                │
┌──────────────────────────────────────▼───────────────────────────────┐
│ Phase 2: 任务创建                                                        │
│                                                                        │
│  HTTP JSON ──[IdempotencyInterceptor]──▶ task_config INSERT           │
│                                             │                          │
│  + 输入: CreateTaskRequest (taskName/taskType/params/cronExpr)        │
│  + 输出: task_config 表 (ID + 配置)                                    │
│  + 幂等: task_idempotency 表 (24h TTL)                                │
└──────────────────────────────────────────────────────────────────────┘
                                                                         │
                                       │ POST /start                     │
                                       ▼                                 │
┌──────────────────────────────────────────────────────────────────────┐
│ Phase 3: 增量挖掘                                                        │
│                                                                        │
│  ES PIT Scroll ──[DeltaMiningExecutor]──▶ List<Object> hits          │
│                                                                        │
│  输入: index, taskConfigId, taskExecutionId                            │
│  输出: List<Object> (= List<Map<String,Object>> ES sources)           │
│  游标: DeltaMiningTracker → task_execution.es_delta_cursor            │
│  保护: Resilience4j Circuit Breaker                                   │
└──────────────────────────────────────────────────────────────────────┘
                                                                         │
                                       │ 写入文件 / 直传                │
                                       ▼                                 │
┌──────────────────────────────────────────────────────────────────────┐
│ Phase 4: Spark Pipeline                                                │
│                                                                        │
│  JSON/Parquet ──[LogIngestStage]──▶ DataFrame ──[NormStage]──▶       │
│  DataFrame ──[RuleMatchStage]──▶ 结果 DataFrame                       │
│                                                                        │
│  + 每个 Stage 后 Checkpoint → HDFS parquet                            │
│  + 零行检测 (Abort/Warn/Skip)                                         │
│  + 失败重试 (3次, 1s/5s/15s backoff)                                  │
└──────────────────────────────────────────────────────────────────────┘
                                                                         │
                                       │ 结果 DataFrame                 │
                                       ▼                                 │
┌──────────────────────────────────────────────────────────────────────┐
│ Phase 5: 证据编排                                                        │
│                                                                        │
│  DataFrame ──[EvidenceBundleCompressor]──▶ .jsonl.gz (HDFS)          │
│  DataFrame ──[HdfsPathBuilder]──────────▶ Parquet (HDFS)              │
│                                                                        │
│  + mining 路径: /data/sec/mining/{date}/task_{id}/{type}/             │
│  + evidence 路径: /data/sec/evidence/{date}/task_{id}/{type}/         │
│  + intermediate 路径: /data/sec/intermediate/{date}/{task}/{stage}/   │
│  + 证据压缩: 13 核心字段过滤 + 去重 + GZIP                             │
└──────────────────────────────────────────────────────────────────────┘
                                                                         │
                                       │ task_execution status=AI_PENDING
                                       ▼                                 │
┌──────────────────────────────────────────────────────────────────────┐
│ Phase 6: AI 研判                                                          │
│                                                                        │
│  Parquet/JSON ──[CrossIndexCorrelator]──▶ correlations dict           │
│  correlations ──[LLMAgent]──────────────▶ analysis dict               │
│  analysis ──[AnalysisResultChecker]─────▶ TaskState                   │
│  analysis ──[ReportGenerator]──────────▶ analysis_report INSERT       │
│                                                                        │
│  + 关联: by_ip / by_user / timeline                                   │
│  + LLM: 3 次重试退避, 降级 → PENDING_MANUAL_REVIEW                    │
│  + 检查: CRITICAL 自动挂起                                             │
│  + 报告: Markdown / JSON 双格式                                       │
└──────────────────────────────────────────────────────────────────────┘
                                                                         │
                       ┌───────────────┬───────────────┐                 │
                       ▼               ▼               ▼                 │
                  ┌──────────┐  ┌──────────────┐  ┌──────────┐          │
                  │ 终态     │  │ 需要人工审核   │  │ BUMP     │          │
                  │ SUCCESS  │  │ PENDING_      │  │ FAILED   │          │
                  └──────────┘  │ MANUAL_REVIEW  │  └──────────┘          │
                                └───────┬───────┘                         │
                                        │                                 │
┌───────────────────────────────────────▼────────────────────────────────┐
│ Phase 7: 人工审核                                                         │
│                                                                         │
│  POST /review ──▶ SUCCESS                                              │
│  POST /reject  ──▶ FAILED                                              │
│                                                                         │
│  + 终态不可逆 — SUCCESS/FAILED/CANCELLED 无出边                         │
└────────────────────────────────────────────────────────────────────────┘
```

---

## 2. Phase 1: 日志接入 — 原始日志 → ES

### 数据格式变换

```
原始日志文本 (Raw Text)
  │
  │  例子:
  │  <134>Jul 10 10:00:00 srv01 sshd[1234]: Failed password for root from 10.0.0.1
  │  或
  │  {"@timestamp":"2026-07-10T10:00:00Z","hostname":"srv01","event_type":"LOGIN",...}
  │
  ▼
[log_normalizer.py]
  │
  ├── source_type = "json"
  │   └── _normalize_json()
  │        └── json.loads() → _flatten() → 递归展开嵌套字段
  │             └── 输出: normalized_fields = {"key.subkey": value, ...}
  │
  ├── source_type = "syslog"
  │   └── _normalize_syslog()
  │        └── SYSLOG_PATTERN 正则匹配
  │             └── 提取: application, pid, priority, message
  │
  ├── source_type = "nginx"
  │   └── _normalize_nginx()
  │        └── NGINX_PATTERN 正则匹配
  │             └── 提取: status, bytes, referer, user_agent
  │
  └── source_type = "unknown"
       └── 原样保留, severity=2 (INFO)
```

### 输出文档结构 (以 host_log 为例)

```json
{
  "@timestamp":    "2026-07-10T10:00:00Z",
  "device_id":     "srv01",
  "hostname":      "srv01",
  "event_type":    "LOGIN",
  "risk_level":    "MEDIUM",
  "message":       "Failed password for root from 10.0.0.1",
  "process_name":  "sshd",
  "process_id":    1234,
  "user_name":     "root",
  "src_ip":        "10.0.0.1",
  "file_path":     null,
  "file_hash":     null,
  "raw_log":       "<134>Jul 10 10:00:00 srv01 sshd[1234]: Failed password..."
}
```

### 存储

Bulk API → ES `sec-host-000001` (写别名 `sec-host`)，`refresh_interval=30s`。

滚转条件: 达到 `50gb` 或 `1d` 时自动创建 `sec-host-000002`，旧索引进入 warm 阶段。

---

## 3. Phase 2: 任务创建 — REST → PostgreSQL

### 数据格式变换

```
HTTP Request (JSON)
  │
  │ POST /api/v1/tasks
  │ Content-Type: application/json
  │ Idempotency-Key: uuid (可选)
  │
  │ Body:
  │ {
  │   "taskName": "主机安全巡检-20260710",
  │   "taskType": "host",
  │   "params": "{\"es_query\": {\"risk_level\": [\"HIGH\", \"CRITICAL\"]}}",
  │   "cronExpr": "0 0 2 * * ?"
  │ }
  │
  ▼
[IdempotencyInterceptor.preHandle]
  │
  │ SELECT task_config_id FROM task_idempotency WHERE idempotency_key = ?
  │
  ├── 存在 → 200 {"id": existingId}  ← 直接返回, 不进 Controller
  │
  └── 不存在 → 放行 → Controller
       │
       ▼
[TaskController.createTask]
  │
  │ 1. TaskConfigService.createTask(request, "system")
  │      ↓
  │    INSERT INTO task_config (task_name, task_type, params::jsonb, ...)
  │      ↓
  │    RETURN id (通过 GeneratedKeyHolder)
  │
  │ 2. 如果有 Idempotency-Key 头:
  │      INSERT INTO task_idempotency (idempotency_key, task_config_id, created_at)
  │      VALUES (?, ?, now()) ON CONFLICT DO NOTHING
  │
  └─▶ 200 {"id": 42}
```

### 输出数据结构

```sql
-- task_config 表
 id  |       task_name        | task_type |      params       |   cron_expr    | enabled
-----+------------------------+-----------+-------------------+----------------+---------
 42  | 主机安全巡检-20260710   | host      | {"es_query": ...} | 0 0 2 * * ?   | false

-- task_idempotency 表
         idempotency_key          | task_config_id |        created_at
----------------------------------+----------------+--------------------------
 a1b2c3d4-e5f6-7890-abcd-ef123456|       42       | 2026-07-10 10:00:00+00
```

---

## 4. Phase 3: 增量挖掘 — ES → 内存对象

### 数据格式变换

```
[触发] POST /api/v1/tasks/{id}/start  →  TaskOrchestrator.executeTask(id)
  │
  │ 1. INSERT task_execution (status=QUEUED)
  │ 2. UPDATE task_execution SET status='RUNNING', started_at=now()
  │
  ▼
[DeltaMiningTracker.getLastRun(index, taskConfigId)]
  │
  │ SELECT es_delta_cursor FROM task_execution
  │ WHERE task_config_id=? AND status='SUCCESS'
  │ ORDER BY finished_at DESC LIMIT 1
  │
  ├── 首次执行: null → since = EPOCH (1970-01-01)
  │                  → 全量挖掘
  │
  └── 重复执行: 2026-07-09T02:00:00Z → since = 上次 finished_at
                    → 增量挖掘
  │
  ▼
[DeltaMiningExecutor.executeDeltaMine(index, taskConfigId, taskExecutionId)]
  │
  │ CircuitBreaker 保护:
  │   50% 失败率阈值 / 20次滑动窗口 / 30s 熔断
  │
  │ 1. ES PIT Open:  esClient.openPointInTime(keepAlive="5m")
  │    → pitId = "26IqM...TGlzdA=="
  │
  │ 2. 循环 search_after:
  │    ┌──────────────────────────────────────────────────┐
  │    │ SearchRequest:                                    │
  │    │   PIT id = pitId                                 │
  │    │   Query: range @timestamp >= since               │
  │    │   Sort: @timestamp ASC                           │
  │    │   Size: 5000                                     │
  │    │                                                  │
  │    │   if search_after != null:                       │
  │    │     search_after = [排序字段值]                   │
  │    └──────────────────────────────────────────────────┘
  │         │
  │         ▼
  │    SearchResponse hits:
  │      ├── 非空 → allHits.addAll(hits)
  │      │        → search_after = hits.last.sort()
  │      │        → 继续循环
  │      └── 空 → break
  │
  │ 3. ES PIT Close
  │
  │ 4. DeltaMiningTracker.recordRun(taskExecutionId, Instant.now())
  │    → UPDATE task_execution SET es_delta_cursor=? WHERE id=?
  │
  └─▶ List<Object> allHits
```

### 输出数据示例

```java
// List<Object> 中每个元素是一个 ES source (Map<String, Object>)
[
  {
    "@timestamp": "2026-07-10T10:00:00Z",
    "device_id": "srv01",
    "hostname": "srv01",
    "event_type": "LOGIN",
    "risk_level": "MEDIUM",
    "src_ip": "10.0.0.1",
    "user_name": "root",
    "process_name": "sshd",
    "process_id": 1234,
    "raw_log": "<134>Jul 10 10:00:00 srv01 sshd[1234]: Failed password for root from 10.0.0.1"
  },
  {
    "@timestamp": "2026-07-10T10:01:00Z",
    "device_id": "srv01",
    "event_type": "FILE_MODIFY",
    "risk_level": "HIGH",
    "file_path": "/etc/shadow",
    "file_hash": "a1b2c3d4e5f6..."
  }
]
```

---

## 5. Phase 4: Spark Pipeline — DataFrame 变换

### 数据格式变换

```
ES hits (List<Map>)
  │
  │ 写入临时 JSON 或直接转为 DataFrame
  │
  ▼
┌─────────────────────────────────────────────────────────────────────┐
│ Stage 1: LogIngestStage                                             │
│                                                                     │
│  输入: sourcePath (/tmp/test_logs.json)                              │
│  动作: ctx.spark.read.json(sourcePath)  或  .parquet(sourcePath)    │
│  自动检测: 文件后缀 .json/.jsonl → JSON, 否则 → Parquet             │
│                                                                     │
│  输出: DataFrame                                                    │
│   Schema: @timestamp, device_id, hostname, event_type, risk_level,  │
│           src_ip, dst_ip, user_name, process_name, process_id,      │
│           file_path, file_hash, raw_log                             │
│   RowCount: 5000                                                    │
│                                                                     │
│  零行检测: count=0 → AbortOnZeroRows → Pipeline 终止                 │
│  Checkpoint → HDFS: /data/sec/intermediate/2026/07/10/task_42/     │
│                     log-ingest/*.parquet                             │
└─────────────────────────────────────────────────────────────────────┘
  │
  │ DataFrame
  ▼
┌─────────────────────────────────────────────────────────────────────┐
│ Stage 2: FieldNormalizeStage                                        │
│                                                                     │
│  输入: DataFrame (schema 可能来自不同源, 字段命名不统一)              │
│  动作: mapping.filter(existingCols.contains(from))                  │
│        .foldLeft(input)(_.withColumnRenamed(from, to))              │
│                                                                     │
│  字段映射表:                                                         │
│    timestamp  → @timestamp   (如果输入是 timestamp 而非 @timestamp)  │
│    raw_message → raw_message (保留)                                 │
│    其余不变: src_ip, dst_ip, src_port, dst_port, protocol,          │
│            risk_level, event_type                                   │
│                                                                     │
│  输出: DataFrame (字段名统一)                                        │
│   RowCount: 5000 (不改变行数)                                        │
│                                                                     │
│  零行检测: count=0 → WarnOnZeroRows (仅警告, 继续)                   │
│  Checkpoint → HDFS: /data/sec/intermediate/2026/07/10/task_42/     │
│                     field-normalize/*.parquet                        │
└─────────────────────────────────────────────────────────────────────┘
  │
  │ DataFrame (已标准化)
  ▼
┌─────────────────────────────────────────────────────────────────────┐
│ Stage 3: RuleMatchStage                                             │
│                                                                     │
│  输入: DataFrame (标准化字段)                                        │
│  动作: input.filter(col("risk_level").isNotNull)                    │
│        → 过滤掉 risk_level 为 null 的噪音行                         │
│                                                                     │
│  输出: DataFrame (仅含 risk_level 非空的行)                          │
│   RowCount: 3200 (部分行被过滤)                                      │
│                                                                     │
│  零行检测: count=0 → AbortOnZeroRows (无风险数据 → 无需 AI 分析)     │
│  Checkpoint → HDFS: /data/sec/intermediate/2026/07/10/task_42/     │
│                     rule-match/*.parquet                             │
└─────────────────────────────────────────────────────────────────────┘
  │
  │ 结果 DataFrame (risk_level IN (LOW, MEDIUM, HIGH, CRITICAL))
  ▼
```

### 关键设计: detectFormat 自动检测

```scala
// bigdata-sec-spark/.../DefaultStages.scala:24
private def detectFormat(path: String): String = {
  if (path.endsWith(".json") || path.endsWith(".jsonl")) "json" else "parquet"
}
```

行为:
| 输入路径 | detected format |
|---|---|
| `/tmp/logs.json` | `json` |
| `/tmp/logs.jsonl` | `json` |
| `/data/sec/evidence/.../part-0000.parquet` | `parquet` |

### Stage 失败重试

```
attemptStage(stage, ctx, input, inputRowCount):
  for attempt <- 0 until stage.maxRetries (默认为 3):
    if attempt > 0:
      Thread.sleep(Seq(1, 5, 15)(attempt - 1) * 1000)  // 退避

    Try(stage.run(ctx, input)) match {
      case Success(result) → return result
      case Failure(e)      → lastError = Some(e.getMessage)  // 继续重试
    }

  // 全部重试失败
  return PipelineResult(error = lastError)
```

---

## 6. Phase 5: 证据编排 — DataFrame → HDFS + 报告记录

### 数据格式变换

```
结果 DataFrame
  │
  ├──▶ HdfsPathBuilder.miningOutput(basePath, taskId, indexType)
  │      → /data/sec/mining/2026/07/10/task_42/host/
  │    df.write.mode("overwrite").parquet(path)
  │      → 目标: 长期存储的结构化挖掘结果
  │
  ├──▶ EvidenceBundleCompressor.compressToJsonLines()
  │      │
  │      │ 输入: List<Map<String, Object>> (Spark 收集到 Driver)
  │      │
  │      │ 1. EvidenceFieldFilter.filter(record)
  │      │      ┌────────────────────────────────────────────┐
  │      │      │ 只保留 CORE_FIELDS (13 个):                 │
  │      │      │ @timestamp, device_id, event_type,         │
  │      │      │ risk_level, src_ip, dst_ip, src_port,      │
  │      │      │ dst_port, protocol, user_name,             │
  │      │      │ process_name, process_id, file_path,       │
  │      │      │ file_hash                                  │
  │      │      └────────────────────────────────────────────┘
  │      │     抛弃: raw_log, message 等全文内容 (压缩比 ~3-5x)
  │      │
  │      │ 2. EvidenceFieldFilter.isDuplicate(record)
  │      │      → 基于 raw_log/message 的 Objects.hash() 去重
  │      │      → contentDedup Set 保持, resetDedup() 可重置
  │      │
  │      │ 3. GZIPOutputStream → BufferedWriter
  │      │      → 每行一个 JSON (JSON Lines 格式)
  │      │      → 输出: evidence_{taskId}_{indexType}_{date}.jsonl.gz
  │      │
  │      └─▶ 输出路径: /data/sec/evidence/2026/07/10/task_42/host/evidence_42_host_20260710.jsonl.gz
  │
  └─▶ UPDATE task_execution SET status='AI_PENDING'
```

### 输出示例 (evidence JSON Line )

```json
{"@timestamp":"2026-07-10T10:00:00Z","device_id":"srv01","event_type":"LOGIN","risk_level":"MEDIUM","src_ip":"10.0.0.1","user_name":"root","process_name":"sshd","process_id":1234}
{"@timestamp":"2026-07-10T10:01:00Z","device_id":"srv01","event_type":"FILE_MODIFY","risk_level":"HIGH","file_path":"/etc/shadow","file_hash":"a1b2c3d4e5f6..."}
```

---

## 7. Phase 6: AI 研判 — 证据 → LLM → 报告

### 数据格式变换

```
证据 JSONL/HDFS Parquet
  │
  │ Python 侧读取 (poll DB 发现 AI_PENDING 状态)
  │
  ▼
[SecurityEvent 构建]
  │
  │ 字段映射:
  │   timestamp  = record["@timestamp"]
  │   device_id  = record["device_id"]
  │   event_type = record["event_type"]
  │   risk_level = record["risk_level"]
  │   src_ip     = record["src_ip"]
  │   dst_ip     = record["dst_ip"]
  │   user_name  = record["user_name"]
  │   raw_fields = record (原始字典)
  │
  │ 截断统计 (如果事件量 > 50):
  │   TruncationStats:
  │     total_received    = 3200
  │     after_dedup       = 3100
  │     by_risk           = {CRITICAL: 2, HIGH: 50, MEDIUM: 200, LOW: 2848}
  │     after_truncation  = 50 (只保留前 50 条给 LLM)
  │     high_risk_lost    = 0 (D11: 高风险丢失数审计)
  │
  ▼
[StructuredInput 组装]
  │
  │ StructuredInput(
  │   task_id = 42,
  │   index_type = "host",
  │   time_range = ("2026-07-10T10:00:00Z", "2026-07-10T10:05:00Z"),
  │   total_events = 3200,
  │   events = [SecurityEvent, ...],  // 最多 50 条
  │   truncation_stats = { ... },
  │   cross_index_correlation = None  // 多索引时填充
  │ )
  │
  ▼
[CrossIndexCorrelator.correlate()]  ← 多索引场景
  │
  │ 输入: events_by_index = {"host": [...], "network": [...], "app": [...]}
  │
  │ 输出:
  │ {
  │   "by_ip": {
  │     "10.0.0.1": [
  │       {"index": "host", "timestamp": "...", "event_type": "LOGIN"},
  │       {"index": "network", "timestamp": "...", "event_type": "NETWORK_CONNECT"}
  │     ]
  │   },
  │   "by_user": {
  │     "root": [
  │       {"index": "host", "timestamp": "...", "event_type": "LOGIN"}
  │     ]
  │   },
  │   "timeline": [
  │     {"index": "host", "timestamp": "2026-07-10T10:00:00Z", "device": "srv01", "event": "LOGIN", "risk": "MEDIUM"},
  │     {"index": "network", "timestamp": "2026-07-10T10:00:05Z", "device": "fw01", "event": "NETWORK_CONNECT", "risk": "HIGH"}
  │   ]
  │ }
  │
  ▼
[LLMAgent.analyze_threats(StructuredInput)]
  │
  │ 1. _build_prompt()  →  格式化的 Claude prompt
  │
  │    ┌──────────────────────────────────────────────────────┐
  │    │ You are a SOC security analyst. Analyze the          │
  │    │ following security events.                          │
  │    │                                                     │
  │    │ Task ID: 42                                         │
  │    │ Index Type: host                                    │
  │    │ Time Range: 2026-07-10T10:00:00Z to                 │
  │    │              2026-07-10T10:05:00Z                    │
  │    │ Total Events: 3200 (showing 50)                     │
  │    │                                                     │
  │    │ Events:                                             │
  │    │ - [2026-07-10T10:00:00Z] srv01 | LOGIN |            │
  │    │   risk=MEDIUM | src=10.0.0.1 | user=root            │
  │    │ - [2026-07-10T10:01:00Z] srv01 | FILE_MODIFY |      │
  │    │   risk=HIGH | path=/etc/shadow                      │
  │    │                                                     │
  │    │ Provide:                                            │
  │    │ 1. THREAT_SUMMARY                                   │
  │    │ 2. ATTACK_CHAIN                                     │
  │    │ 3. RISK_ASSESSMENT                                  │
  │    │ 4. AFFECTED_ASSETS                                  │
  │    │ 5. RECOMMENDATIONS                                  │
  │    └──────────────────────────────────────────────────────┘
  │
  │ 2. 重试逻辑 (D12):
  │    ┌─────┬─────────┬──────────┐
  │    │ 尝试 │ 退避时间 │   结果    │
  │    ├─────┼─────────┼──────────┤
  │    │  1  │   0s    │ ✅ 成功   │
  │    │  2  │   1s    │ ❌ 重试   │
  │    │  3  │   4s    │ ❌ 重试   │
  │    │  4  │  15s    │ ❌ 降级   │
  │    └─────┴─────────┴──────────┘
  │
  │    第 4 次失败 → 返回:
  │      {"error": "LLM unavailable: ...",
  │       "fallback": true,
  │       "requires_manual_review": true}
  │
  │ 3. _parse_response() — 正则分割 5 个段落:
  │    ┌────────────────────────────────────────────────────┐
  │    │ 1. THREAT_SUMMARY                                  │
  │    │ Detected unauthorized access attempt to srv01      │
  │    │ followed by critical file modification.            │
  │    │                                                    │
  │    │ 2. ATTACK_CHAIN                                    │
  │    │ 10:00:00 - Brute force SSH login (MEDIUM)          │
  │    │ 10:01:00 - Privilege escalation via /etc/shadow    │
  │    │           modification (HIGH)                      │
  │    │                                                    │
  │    │ 3. RISK_ASSESSMENT                                 │
  │    │ CRITICAL: Potential root compromise                │
  │    │ HIGH: Unauthorized file modification               │
  │    │                                                    │
  │    │ 4. AFFECTED_ASSETS                                 │
  │    │ srv01 (host)                                       │
  │    │ root (user)                                        │
  │    │                                                    │
  │    │ 5. RECOMMENDATIONS                                 │
  │    │ - Rotate root password immediately                 │
  │    │ - Review sshd config for fail2ban                  │
  │    │ - Enable file integrity monitoring                 │
  │    └────────────────────────────────────────────────────┘
  │
  ▼
[AnalysisResultChecker]
  │
  │ requires_review(analysis_result):
  │   analysis_result.get("fallback") == true  → True (LLM 不可用)
  │   "CRITICAL" in analysis_result["RISK_ASSESSMENT"].upper()  → True
  │   否则 → False
  │
  │ 本例: RISK_ASSESSMENT 含 "CRITICAL" → return True
  │
  │ get_task_state(analysis_result):
  │   requires_review → return "PENDING_MANUAL_REVIEW"
  │   否则            → return "SUCCESS"
  │
  │ 本例: return "PENDING_MANUAL_REVIEW"
  │
  ▼
[ReportGenerator.generate(analysis_result, task_info)]
  │
  │ 输出:
  │ {
  │   "title": "Security Analysis Report — 主机安全巡检-20260710",
  │   "generated_at": "2026-07-10T10:05:00Z",
  │   "task_id": 42,
  │   "summary": "Detected unauthorized access...",
  │   "attack_chain": "10:00:00 - Brute force SSH login...",
  │   "risk_assessment": "CRITICAL: Potential root compromise...",
  │   "affected_assets": "srv01 (host), root (user)",
  │   "evidence_count": 3200,
  │   "recommendations": "- Rotate root password immediately...",
  │   "report_type": "standard",
  │   "llm_fallback": false,
  │   "requires_manual_review": true
  │ }
  │
  ▼
[TaskConfigService.createReport(...)]
  │
  │ INSERT INTO analysis_report
  │   (task_execution_id, report_type, title, summary,
  │    threat_level, evidence_path, raw_result, created_at)
  │ VALUES (42, 'standard', 'Security Analysis Report — ...',
  │         'Detected unauthorized access...', 'CRITICAL',
  │         '/data/sec/evidence/2026/07/10/task_42/host/',
  │         '{"THREAT_SUMMARY": "...", ...}'::jsonb, now())
  │
  ▼
[状态更新]
  │
  │ UPDATE task_execution
  │ SET status = 'PENDING_MANUAL_REVIEW'
  │ WHERE id = ?
```

---

## 8. Phase 7: 人工审核 — 人工确认 → 终态

### 数据格式变换

```
┌──────────────────────────────────────────────────────────────────────┐
│  POST /api/v1/tasks/42/review                                        │
│  POST /api/v1/tasks/42/reject                                        │
│                                                                      │
│  (pending 实现 — 状态机已就绪, API 端点尚未实现)                       │
│                                                                      │
│  预期效果:                                                            │
│    review: UPDATE task_execution SET status='SUCCESS', finished_at=now()│
│    reject: UPDATE task_execution SET status='FAILED',  finished_at=now()│
│    + 审计日志: INSERT INTO audit_log (user_id, action, ...)           │
│                                                                      │
│  终态不可逆:                                                         │
│    SUCCESS/FAILED/CANCELLED → 无出边                                  │
└──────────────────────────────────────────────────────────────────────┘
```

---

## 9. 异常流: 超时 / 取消 / 降级

### 9.1 超时流程

```
[TaskTimeoutWatcher] — 每 5 分钟扫描
  │
  │ SELECT ... WHERE status='RUNNING' AND started_at < (now() - 2h)
  │ SELECT ... WHERE status='AI_PENDING' AND started_at < (now() - 30min)
  │
  ├── RUNNING 超时:
  │     UPDATE task_execution
  │     SET status='FAILED', error_message='Timed out in RUNNING state', finished_at=now()
  │     WHERE status='RUNNING' AND started_at < ?
  │
  └── AI_PENDING 超时:
        UPDATE task_execution
        SET status='FAILED', error_message='Timed out in AI_PENDING state', finished_at=now()
        WHERE status='AI_PENDING' AND started_at < ?
```

### 9.2 取消流程

```
POST /api/v1/tasks/42/cancel
  │
  │ 1. TaskConfigService.getExecutionsByTaskConfigId(42)
  │    → List of task_execution 记录
  │
  │ 2. 找到 status IN ('RUNNING', 'QUEUED') 的记录
  │    → execId=42, pipelineId="application_20260710_0001"
  │
  │ 3. TaskOrchestrator.cancelTask(execId, pipelineId)
  │      │
  │      ├── SparkJobKiller.killByAppId("application_20260710_0001")
  │      │     PUT {rmUrl}/ws/v1/cluster/apps/application_20260710_0001/state
  │      │     Body: {"state": "KILLED"}
  │      │     └── 本地模式: rmUrl 为空 → log.warn (无害)
  │      │
  │      └── UPDATE task_execution SET status='CANCELLED', finished_at=now() WHERE id=42
```

### 9.3 LLM 降级流程

```
LLMAgent.analyze_threats() 失败 (3 次重试后):
  │
  │ 返回:
  │   {
  │     "error": "LLM unavailable: ConnectionError('...')",
  │     "fallback": true,
  │     "requires_manual_review": true
  │   }
  │
  ▼
AnalysisResultChecker:
  requires_review = true  (因为 fallback == true)
  get_task_state  = "PENDING_MANUAL_REVIEW"
  │
  ▼
生成降级报告:
  │
  │ ReportGenerator.generate():
  │   summary: "LLM analysis unavailable — manual review required"
  │   attack_chain: ""
  │   risk_assessment: ""
  │   affected_assets: ""
  │   recommendations: "LLM temporarily unavailable. Review raw evidence manually."
  │
  ▼
INSERT analysis_report (含 fallback=True 标记)
UPDATE task_execution SET status='PENDING_MANUAL_REVIEW'
  │
  ▼
人工审核 → review (SUCCESS) 或 reject (FAILED)
```

### 9.4 零行数据流

```
LogIngestStage 读取 0 行:
  │
  │ config.onZeroRows = AbortOnZeroRows  (PipelineConfig)
  │
  │ → PipelineOrchestrator:
  │     "Stage 'log-ingest' produced 0 rows"
  │     → 立即返回, 不执行后续 Stage
  │     → List[PipelineResult] 含 error="Stage 'log-ingest' produced 0 rows"
  │
  │ → LogMiningJob:
  │     println("[FAIL] rows=0 Stage 'log-ingest' produced 0 rows")
  │     System.exit(2)
```

### 9.5 Circuit Breaker 熔断流

```
DeltaMiningExecutor.executeDeltaMine() — CircuitBreaker 状态机:

  CLOSED (正常)
    │ 连续 5 次调用中 50%+ 失败
    ▼
  OPEN (熔断)
    │ 30s 后
    ▼
  HALF_OPEN (半开)
    │ 允许 3 次探测调用
    ├── 全部成功 → CLOSED
    └── 任一失败 → OPEN (重置 30s 计时)
```

---

## 10. 完整数据格式变换图谱

### 格式变换总览

```
阶段               输入格式                变换操作              输出格式
───               ────────               ────────              ────────
日志接入          Raw Text (Syslog/      正则/JSON 解析         Structured JSON
                 Nginx/JSON/未知)         → 结构化 → ES Bulk    (ES 文档)

任务创建          HTTP JSON              反序列化 → SQL INSERT  PostgreSQL 行
                 (CreateTaskRequest)                           (task_config)

增量挖掘          ES 文档                 PIT + search_after    List<Map>
                                         → 反序列化为 Map       (内存对象)

Spark Ingest     JSON/Parquet 文件        spark.read.format()   DataFrame

Spark Normalize  DataFrame               withColumnRenamed()   DataFrame (重命名)

Spark Match      DataFrame(已标准化)       filter(isNotNull)     DataFrame (过滤)

证据压缩          DataFrame → List<Map>    字段过滤 + 去重       .jsonl.gz (HDFS)
                                         + GZIP

挖掘存储          DataFrame               write.parquet()       Parquet (HDFS)

AI 输入          JSONL → List<Security   Deserialize + 截断     StructuredInput
                 Event>

跨索引关联        Dict[str, List<SE>]     IP/User 聚合 + 排序   correlation dict

LLM 分析          StructuredInput         Prompt 构建 →        dict(5 字段)
                                         Claude API →
                                         响应解析

报告生成          dict(5 字段)            映射 → JSON 序列化    Python dict →
                                                               analysis_report 行

人工审核          HTTP POST              状态 UPDATE           终态 DB 行
```

### 字段映射追踪

从原始日志到最终报告的字段映射:

```
原始 Syslog:                            ES host_log:                          Spark DataFrame:
  <134>Jul 10 10:00:00 srv01            @timestamp: 2026-07-10T10:00:00Z      @timestamp
  sshd[1234]: Failed password            device_id:  srv01                    device_id
  for root from 10.0.0.1                hostname:   srv01                    hostname
                                         event_type: LOGIN                    event_type
                                         risk_level: MEDIUM                   risk_level
                                         message:    Failed password...       (dropped after filter)
                                         process_name: sshd                   process_name
                                         process_id: 1234                    process_id
                                         user_name:  root                     user_name
                                         src_ip:     10.0.0.1                src_ip
                                         raw_log:    <134>Jul 10...          (dropped in EvidenceFieldFilter)

Evidence JSONL:                          LLM Input:                          LLM Output:
  @timestamp                             [event 0]: 10:00:00 srv01           THREAT_SUMMARY
  device_id                               LOGIN MEDIUM 10.0.0.1 root         ATTACK_CHAIN
  event_type                             [event 1]: 10:01:00 srv01           RISK_ASSESSMENT
  risk_level                              FILE_MODIFY HIGH /etc/shadow        AFFECTED_ASSETS
  src_ip                                                                      RECOMMENDATIONS
  user_name
  process_name
  process_id
  file_path
  file_hash

analysis_report 行:
  title:        Security Analysis Report — ...
  summary:      THREAT_SUMMARY 的值
  attack_chain: (embedded in summary)
  risk:         RISK_ASSESSMENT 中提取的级别 (CRITICAL / HIGH / ...)
  raw_result:   整个 LLM 响应的 JSONB
  evidence_path: /data/sec/evidence/.../
```

### 文件写入总览

```
┌──────────────┬───────────────────────────────────────┬──────────────────────┐
│    阶段       │                写入位置                │        格式          │
├──────────────┼───────────────────────────────────────┼──────────────────────┤
│ 日志接入      │ ES sec-{host,network,app,audit}-*     │ JSON 文档            │
│ 任务创建      │ PostgreSQL task_config                │ SQL 行               │
│ 幂等记录      │ PostgreSQL task_idempotency           │ SQL 行               │
│ 执行记录      │ PostgreSQL task_execution             │ SQL 行 (含游标状态)   │
│ Checkpoint   │ HDFS /intermediate/.../{stage}/*.parquet│ Parquet + Snappy    │
│ 挖掘结果      │ HDFS /mining/.../*.parquet             │ Parquet + Snappy    │
│ 证据包        │ HDFS /evidence/.../*.jsonl.gz          │ JSON Lines + GZIP   │
│ AI 报告       │ PostgreSQL analysis_report             │ SQL 行 + JSONB      │
│ 审计日志      │ PostgreSQL audit_log                   │ SQL 行 + JSONB      │
│ 监控指标      │ Prometheus TSDB                        │ 时序数据             │
└──────────────┴───────────────────────────────────────┴──────────────────────┘
```
