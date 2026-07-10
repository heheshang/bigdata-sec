# Incr1 — 最小闭环验证 技术设计

## 1. 架构总览 (Incr1 Scope)

```
┌─────────────────────────────────────────────┐
│              Airflow (DAG 编排)              │
│  ┌──────────┐ ┌──────────┐ ┌──────────────┐ │
│  │Index A   │ │Index B   │ │ ... Index E  │ │
│  │spark-sub │ │spark-sub │ │ spark-sub    │ │
│  └────┬─────┘ └────┬─────┘ └──────┬───────┘ │
│       └────────────┼──────────────┘          │
│               ┌────▼─────┐                   │
│               │ 聚合回调   │                   │
│               │(Airflow → │                   │
│               │ Java API) │                   │
│               └────┬─────┘                   │
└────────────────────┼────────────────────────┘
                     │ HTTP callback
┌────────────────────▼────────────────────────┐
│        Java 服务 (bigdata-sec-api)            │
│  ┌──────────────┐ ┌──────────────────────┐   │
│  │AirflowClient │ │AI 研判触发             │   │
│  │(trigger DAG, │ │(读取 HDFS bundle →   │   │
│  │ poll status) │ │ Python Agent)        │   │
│  └──────────────┘ └──────────┬───────────┘   │
└──────────────────────────────┼───────────────┘
                               │ subprocess
┌──────────────────────────────▼───────────────┐
│       Python AI 研判 (bigdata-sec-python)     │
│  Structurizer → LLMAgent → ReportGenerator   │
│        输出: ES security_reports 索引          │
└──────────────────────────────────────────────┘

Spark 作业内部 (每个索引独立 Application):
┌──────────────────────────────────────────┐
│ PySpark Script (差集 + bundle)            │
│  ┌──────────┐ ┌──────────┐ ┌──────────┐ │
│  │ES Reader │→│Diff Calc │→│Bundle Gen│ │
│  │(当前窗口) │ │(left_anti│ │(实体聚合)  │ │
│  │          │ │ + BF)    │ │          │ │
│  └──────────┘ └──────────┘ └────┬─────┘ │
│                                 ▼        │
│                           HDFS /bundles/ │
└──────────────────────────────────────────┘
```

## 2. 数据流

```
[1] 用户/系统 → POST /api/v1/hunt/tasks → Java 服务
[2] Java 服务 → Airflow REST API (POST /dags/threat_hunt_pipeline/dagRuns)
    Body: { index_list: [host,network,app,audit,auth], window_start, window_end, baseline_date }
[3] Airflow DAG → 为每个索引 fork 独立 spark-submit 任务
    spark-submit mining_historical_diff.py \
      --index <name> \
      --es-hosts <hosts> \
      --window-start <ts> \
      --window-end <ts> \
      --baseline-date <dt> \
      --fingerprint-fields <fields> \
      --output-dir /data/bundles/<task_id>/
[4] 每个 PySpark Application:
    4a. 从 ES 读取当前窗口数据 (es-hadoop)
    4b. 从 HDFS 读取对应索引基线 Parquet
    4c. 构建 Bloom Filter → left_anti_join → 新增事件
    4d. 按实体聚合 → agent-bundle JSON → HDFS /bundles/<task_id>/<index>/
[5] 所有索引任务完成后 → Airflow 回调 Java API
    POST /api/v1/hunt/tasks/<id>/callback?status=mining_done
[6] Java 服务 → 读取 HDFS /bundles/<task_id>/ 所有 bundle
[7] Java 服务 → 调用 Python AI Agent (subprocess)
    python3 run_agent.py --input /tmp/bundles_<task_id>.json
[8] Python Agent → Structurizer → LLM → ReportGenerator
[9] 报告写入 ES security_reports 索引
[10] Java 服务更新任务状态为 SUCCESS
```

## 3. 模块边界与合约

### 3.1 Airflow DAG — `dags/threat_hunt_pipeline.py`

```python
# 位置: bigdata-sec-python/airflow/dags/threat_hunt_pipeline.py
# 参数通过 DAG run conf 传入:
# {
#   "task_id": "uuid",
#   "indices": ["host","network","app","audit","auth"],
#   "window_start": "2026-07-10T00:00:00Z",
#   "window_end": "2026-07-10T01:00:00Z",
#   "baseline_date": "2026-07-09",
#   "fingerprint_fields": {"host": "src_ip+dest_ip+process_hash", ...},
#   "callback_url": "http://java-service:8080/api/v1/hunt/tasks/{task_id}/callback"
# }
```

DAG 结构:
- `Start` → `ParallelMining` (TaskGroup, 每个索引一个 PythonOperator 或 BashOperator)
  - 每个节点执行: `spark-submit --master local[*] mining_historical_diff.py ...`
- `ParallelMining` → `AggregateCheck` (验证所有索引产出完毕)
- `AggregateCheck` → `CallbackJava` (SimpleHttpOperator → POST callback)

### 3.2 PySpark 差集脚本 — `mining/scripts/mining_historical_diff.py`

```
输入: CLI 参数 (index, es_hosts, window, baseline_date, fingerprint_fields, output_dir)
处理:
  1. 读取 df_current = spark.read.format("es").options(...).load()
  2. 读取 df_baseline = spark.read.parquet(f"{baseline_path}/dt={baseline_date}")
  3. 构建 Bloom Filter on df_baseline 指纹列
  4. 左表 BF 预过滤: df_filtered = df_current.filter(bf_filter_udf(col("fingerprint")))
  5. left_anti_join: df_new = df_filtered.join(df_baseline, on=["fingerprint"], how="left_anti")
  6. 实体聚合 → 生成 bundle JSON
输出: HDFS /data/bundles/<task_id>/<index>/*.json
```

### 3.3 Agent-bundle Schema

```json
{
  "bundle_id": "uuid",
  "task_id": "string",
  "source_index": "string",
  "entity": {"type": "ip|hostname|user", "value": "string"},
  "time_start": "ISO8601",
  "time_end": "ISO8601",
  "summary": "string (LLM 可读摘要)",
  "statistics": {
    "event_count": 45,
    "unique_dest_ips": 12,
    "data_transfer_bytes": 1024000
  },
  "timeline": [
    {
      "ts": "ISO8601",
      "index": "netflow",
      "event_type": "conn",
      "source_ip": "10.1.2.3",
      "destination_ip": "203.0.113.5",
      "action": "allow",
      "message": "简短描述"
    }
  ]
}
```

### 3.4 Java Service — 新增组件

| 类 | 包 | 职责 |
|---|----|------|
| `AirflowClient` | `com.bigdata.sec.service.pipeline` | Airflow REST API 客户端：triggerDag(), getDagRunStatus() |
| `HdfsBundleReader` | `com.bigdata.sec.service.evidence` | 读取 HDFS 某 task_id 下所有 bundle JSON，合并为 LLM 输入 |
| `AgentBundleService` | `com.bigdata.sec.service.evidence` | 编排 bundle 读取 → Python Agent 调用 → 报告落库 |

### 3.5 回调接口

```
POST /api/v1/hunt/tasks/{id}/callback?status={status}
Headers: X-Signature: <hmac-sha256(secret, task_id+status)>
Body: {
  "index_results": [
    {"index": "host", "status": "success", "bundle_count": 12, "path": "/data/bundles/<task_id>/host/"}
  ]
}
```

### 3.6 新增 ES 索引模板

`bigdata-sec-es/mappings/auth_log.json`:
```json
{
  "index_patterns": ["sec-auth-*"],
  "template": {
    "settings": { "number_of_shards": 3, "number_of_replicas": 1 },
    "mappings": {
      "properties": {
        "@timestamp": { "type": "date" },
        "event.type": { "type": "keyword" },
        "source.ip": { "type": "ip" },
        "destination.ip": { "type": "ip" },
        "host.name": { "type": "keyword" },
        "message": { "type": "text" },
        "auth.action": { "type": "keyword" },
        "auth.user": { "type": "keyword" },
        "auth.method": { "type": "keyword" },
        "auth.result": { "type": "keyword" },
        "auth.mfa_type": { "type": "keyword" }
      }
    }
  }
}
```

## 4. 关键设计决策

| # | 决策 | 理由 |
|---|------|------|
| DD1 | 独立 PySpark 脚本 (非扩展 Scala PipelineOrchestrator) | Airflow 直接 spark-submit，不与现有 Scala 管道耦合；可独立升级/回滚 |
| DD2 | 历史差集用 Bloom Filter 预过滤 | 基线数据远大于增量窗口，BF 可大幅减少 shuffle 量 |
| DD3 | callback 使用 HMAC 签名 | 防止 Airflow → Java 回调被伪造 |
| DD4 | bundle 按实体聚合在 PySpark 内 | 数据在 Spark 内存中直接处理，避免额外 I/O roundtrip |
| DD5 | Airflow 独立 compose 文件 + 独立元数据库 | schema 与业务 PG 隔离，按需启动 |

## 5. Dev 环境

```
组成:
- docker-compose.yml: PG, ES, Prometheus, Grafana (现有)
- docker-compose.airflow.yml: Airflow webserver, scheduler, worker, airflow-db (PG)
- PySpark: Spark local 模式 (spark.master=local[*])
- HDFS: dev 环境下用本地文件系统模拟 (/tmp/hdfs_data/)

启动步骤:
  docker compose -f docker-compose.yml up -d
  docker compose -f docker-compose.airflow.yml up -d
  # 手动或脚本触发 E2E 测试
```

## 6. 兼容性与迁移

- 现有增量挖掘 (PIT + search_after) 保持不动，并行存在
- 新增 PySpark 脚本放在 `bigdata-sec-python/mining/` 目录下
- 新增 Airflow DAG 放在 `bigdata-sec-python/airflow/dags/` 目录
- 现有 Java 服务无需修改 ES 增量挖掘流程
- 新回调接口不影响现有 REST API
