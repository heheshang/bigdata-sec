# SOC Security Operations Platform Implementation Plan

> **For Claude:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Build a full-stack enterprise SOC platform with Spark-on-YARN distributed mining, ES multi-index retrieval, async task pipeline, and LLM Agent intelligent analysis.

**Architecture:** Five-layer architecture: AI Analysis (LLM Agent) → Backend Service (Java API + async worker) → Big Data Compute (Spark on YARN) → Retrieval & Storage (ES + HDFS) → Persistent Data (PostgreSQL). Decoupled layers with traceable task lifecycle.

**Tech Stack:** Scala 2.12/Spark 3.x, Java 17/Spring Boot 3.x, Python 3.11, Elasticsearch 8.x, PostgreSQL 15, HDFS 3.x, YARN, Claude API/MCP

---

## Phase 0: Project Scaffolding & Infrastructure

### Task 0.1: Create Maven Multi-Module Project (Java)

**Files:**
- Create: `pom.xml` (root)
- Create: `bigdata-sec-core/pom.xml`
- Create: `bigdata-sec-core/bigdata-sec-api/pom.xml`
- Create: `bigdata-sec-core/bigdata-sec-common/pom.xml`
- Create: `bigdata-sec-core/bigdata-sec-dal/pom.xml`
- Create: `bigdata-sec-core/bigdata-sec-service/pom.xml`
- Create: `bigdata-sec-core/bigdata-sec-worker/pom.xml`

**Step 1: Create root pom.xml**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <groupId>com.bigdata.sec</groupId>
    <artifactId>bigdata-sec</artifactId>
    <version>1.0.0-SNAPSHOT</version>
    <packaging>pom</packaging>
    <modules>
        <module>bigdata-sec-core</module>
        <module>bigdata-sec-spark</module>
    </modules>
    <properties>
        <java.version>17</java.version>
        <spring-boot.version>3.2.0</spring-boot.version>
        <maven.compiler.source>17</maven.compiler.source>
        <maven.compiler.target>17</maven.compiler.target>
    </properties>
</project>
```

**Step 2: Create core aggregator pom.xml**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0" ...>
    <parent>
        <groupId>com.bigdata.sec</groupId>
        <artifactId>bigdata-sec</artifactId>
        <version>1.0.0-SNAPSHOT</version>
    </parent>
    <artifactId>bigdata-sec-core</artifactId>
    <packaging>pom</packaging>
    <modules>
        <module>bigdata-sec-api</module>
        <module>bigdata-sec-common</module>
        <module>bigdata-sec-dal</module>
        <module>bigdata-sec-service</module>
        <module>bigdata-sec-worker</module>
    </modules>
    <dependencies>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-web</artifactId>
        </dependency>
        <dependency>
            <groupId>org.postgresql</groupId>
            <artifactId>postgresql</artifactId>
            <scope>runtime</scope>
        </dependency>
    </dependencies>
</project>
```

**Step 3: Create Spark Scala SBT project structure**

- Create: `bigdata-sec-spark/build.sbt`
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/SparkJobApp.scala`
- Create: `bigdata-sec-spark/src/test/scala/com/bigdata/sec/spark/ExampleSpec.scala`

**Step 4: Create Python project structure**

- Create: `bigdata-sec-python/requirements.txt`
- Create: `bigdata-sec-python/setup.py`
- Create: `bigdata-sec-python/bigdata_sec/__init__.py`
- Create: `bigdata-sec-python/bigdata_sec/preprocessing/__init__.py`
- Create: `bigdata-sec-python/bigdata_sec/rules/__init__.py`

**Step 5: Create Docker compose for local dev**

- Create: `docker/docker-compose.yml`
- Create: `docker/services/postgres/init.sql`

**Step 6: Verify**

Run: `mvn compile` — Expected: BUILD SUCCESS
Run: `cd bigdata-sec-python && python -m pytest tests/ -v` — Expected: no test failures

**Step 7: Commit**

```bash
git init
git add -A
git commit -m "chore: scaffold multi-module SOC platform project"

```

---

### Task 0.2: PostgreSQL Schema Design (Flyway)

**Files:**
- Create: `bigdata-sec-core/bigdata-sec-dal/src/main/resources/db/migration/V1__task_config.sql`
- Create: `bigdata-sec-core/bigdata-sec-dal/src/main/resources/db/migration/V2__task_execution.sql`
- Create: `bigdata-sec-core/bigdata-sec-dal/src/main/resources/db/migration/V3__analysis_report.sql`
- Create: `bigdata-sec-core/bigdata-sec-dal/src/main/resources/db/migration/V4__audit_log.sql`

**D1 implemented: Flyway versioned migrations.** All DDL goes through
Flyway (`org.flywaydb:flyway-core`). Migrations are versioned SQL files in
`src/main/resources/db/migration/`. Schema changes are additive only (no
destructive ALTER/DROP in V-migrations — use U-migration scripts for rollback).

**Step 1: Add Flyway dependency to pom.xml**

```xml
<dependency>
    <groupId>org.flywaydb</groupId>
    <artifactId>flyway-core</artifactId>
</dependency>
```

**Step 2: Write V1 DDL for task configuration**

```sql
-- 001_task_config.sql
CREATE TABLE task_config (
    id              BIGSERIAL PRIMARY KEY,
    task_name       VARCHAR(128) NOT NULL,
    task_type       VARCHAR(32)  NOT NULL,  -- SPARK_MINING | ES_DELTA | AI_ANALYSIS
    params          JSONB        NOT NULL DEFAULT '{}',
    cron_expr       VARCHAR(64),             -- optional scheduling
    enabled         BOOLEAN      NOT NULL DEFAULT true,
    created_by      VARCHAR(64)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_task_config_type ON task_config(task_type);
```

**Step 2: Write DDL for task execution state machine**

```sql
-- 002_task_execution.sql
CREATE TYPE task_status AS ENUM (
    'PENDING', 'QUEUED', 'RUNNING', 'AI_PENDING', 'SUCCESS', 'FAILED', 'CANCELLED'
);

CREATE TABLE task_execution (
    id              BIGSERIAL PRIMARY KEY,
    task_config_id  BIGINT       NOT NULL REFERENCES task_config(id),
    status          task_status  NOT NULL DEFAULT 'PENDING',
    pipeline_id     VARCHAR(64),             -- Spark/YARN application ID
    es_query_params JSONB,
    error_message   TEXT,
    resource_usage  JSONB,                   -- {cpu: 4, memory_mb: 8192, duration_sec: 300}
    started_at      TIMESTAMPTZ,
    finished_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_task_exec_status ON task_execution(status);
CREATE INDEX idx_task_exec_config ON task_execution(task_config_id);
```

**Step 3: Write DDL for analysis reports**

```sql
-- 003_analysis_report.sql
CREATE TABLE analysis_report (
    id              BIGSERIAL PRIMARY KEY,
    task_execution_id BIGINT     NOT NULL REFERENCES task_execution(id),
    report_type     VARCHAR(32)  NOT NULL,   -- THREAT_ANALYSIS | DAILY_SUMMARY | INCIDENT
    title           VARCHAR(256) NOT NULL,
    summary         TEXT,
    threat_level    VARCHAR(16),             -- CRITICAL | HIGH | MEDIUM | LOW
    evidence_path   VARCHAR(512),            -- HDFS path to evidence bundle
    raw_result      JSONB,                   -- full AI analysis result
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_report_exec ON analysis_report(task_execution_id);
```

**Step 4: Write DDL for audit logs**

```sql
-- 004_audit_log.sql
CREATE TABLE audit_log (
    id              BIGSERIAL PRIMARY KEY,
    user_id         VARCHAR(64)  NOT NULL,
    action          VARCHAR(64)  NOT NULL,   -- TASK_CREATE | TASK_START | TASK_CANCEL
    target_type     VARCHAR(32),
    target_id       BIGINT,
    detail          JSONB,
    ip_address      INET,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_audit_user ON audit_log(user_id);
CREATE INDEX idx_audit_time ON audit_log(created_at);
```

**Step 5: Commit**

```bash
git add sql/
git commit -m "feat: add PostgreSQL schema for task state machine and reports"

```

---

### Task 0.3: ES Index Mapping Templates + ILM Policy

**D2 implemented: ILM lifecycle for all security indices.** Each index template
is paired with an ILM policy: 30 days in hot phase (rollover at 50GB or
1 day), 90 days in warm phase (force merge, shrink), then delete.

**Files:**
- Create: `bigdata-sec-es/mappings/host_log.json`
- Create: `bigdata-sec-es/mappings/network_log.json`
- Create: `bigdata-sec-es/mappings/app_log.json`
- Create: `bigdata-sec-es/mappings/audit_log.json`
- Create: `bigdata-sec-es/ilm/security-lifecycle.json`

**Step 1: Create ILM policy**

```json
{
  "policy": {
    "phases": {
      "hot": {
        "min_age": "0ms",
        "actions": {
          "rollover": { "max_size": "50gb", "max_age": "1d" },
          "set_priority": { "priority": 100 }
        }
      },
      "warm": {
        "min_age": "30d",
        "actions": {
          "forcemerge": { "max_num_segments": 1 },
          "shrink": { "number_of_shards": 1 },
          "allocate": { "require": { "data_tier": "data_warm" } },
          "set_priority": { "priority": 50 }
        }
      },
      "delete": {
        "min_age": "180d",
        "actions": { "delete": {} }
      }
    }
  }
}
```

**Step 2: Create host log mapping (with ILM alias)**

```json
{
  "index_patterns": ["sec-host-*"],
  "template": {
    "settings": {
      "number_of_shards": 3,
      "number_of_replicas": 1,
      "refresh_interval": "30s",
      "index.lifecycle.name": "security-lifecycle",
      "index.lifecycle.rollover_alias": "sec-host"
    },
    "mappings": {
      "properties": {
        "@timestamp":      { "type": "date" },
        "device_id":       { "type": "keyword" },
        "hostname":        { "type": "keyword" },
        "event_type":      { "type": "keyword" },
        "risk_level":      { "type": "keyword" },
        "message":         { "type": "text" },
        "process_name":    { "type": "keyword" },
        "process_id":      { "type": "integer" },
        "user_name":       { "type": "keyword" },
        "src_ip":          { "type": "ip" },
        "dst_ip":          { "type": "ip" },
        "file_path":       { "type": "keyword" },
        "file_hash":       { "type": "keyword" },
        "raw_log":         { "type": "text", "index": false }
      }
    }
  }
}
```

**Step 3: Create network/App/Audit log mappings** (same ILM pattern)

```json
{
  "index_patterns": ["sec-network-*"],
  "template": {
    "settings": { "number_of_shards": 5, "number_of_replicas": 1, "refresh_interval": "30s" },
    "mappings": {
      "properties": {
        "@timestamp":    { "type": "date" },
        "device_id":     { "type": "keyword" },
        "event_type":    { "type": "keyword" },
        "risk_level":    { "type": "keyword" },
        "src_ip":        { "type": "ip" },
        "src_port":      { "type": "integer" },
        "dst_ip":        { "type": "ip" },
        "dst_port":      { "type": "integer" },
        "protocol":      { "type": "keyword" },
        "action":        { "type": "keyword" },
        "bytes_sent":    { "type": "long" },
        "bytes_received":{ "type": "long" },
        "raw_log":       { "type": "text", "index": false }
      }
    }
  }
}
```

**Step 3: Create app/audit log mappings (same pattern)**

**Step 4: Commit**

```bash
git add bigdata-sec-es/mappings/
git commit -m "feat: add ES index mapping templates for 4 security log types"

```

---

### Task 0.4: HDFS Directory Structure

**Files:**
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/output/HdfsPathBuilder.scala`

**Step 1: Implement path builder**

```scala
package com.bigdata.sec.spark.output

import java.time.LocalDate
import java.time.format.DateTimeFormatter

object HdfsPathBuilder {

  private val dateFmt = DateTimeFormatter.ofPattern("yyyy/MM/dd")

  def miningOutput(basePath: String, taskId: Long, indexType: String): String = {
    val date = LocalDate.now().format(dateFmt)
    s"$basePath/mining/$date/task_$taskId/$indexType"
  }

  def evidenceBundle(basePath: String, taskId: Long, indexType: String): String = {
    val date = LocalDate.now().format(dateFmt)
    s"$basePath/evidence/$date/task_$taskId/$indexType"
  }

  def intermediateOutput(basePath: String, taskId: Long, stage: String): String = {
    val date = LocalDate.now().format(dateFmt)
    s"$basePath/intermediate/$date/task_$taskId/$stage"
  }
}
```

**Step 2: Commit**

```bash
git add bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/output/
git commit -m "feat: add HDFS path builder with date-task-index hierarchy"

```

---

### Task 0.5: Observability + Secrets Management

**D3/D15 implemented: Micrometer + Prometheus + Grafana + env-based secrets.**

**Files:**
- Create: `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/observability/MetricsConfig.java`
- Create: `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/observability/TaskMetrics.java`
- Create: `deploy/grafana/dashboards/task-overview.json`
- Create: `.env.example`

**Step 1: Add Micrometer + Prometheus dependency**

```xml
<dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-registry-prometheus</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```

**Step 2: Configure metrics in application.yml**

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,metrics,prometheus
  metrics:
    tags:
      application: bigdata-sec
    export:
      prometheus:
        enabled: true
```

**Step 3: Define task-level metrics**

```java
@Component
public class TaskMetrics {
    private final Counter taskCreated;
    private final Counter taskSuccess;
    private final Counter taskFailed;
    private final Timer taskDuration;
    private final Gauge tasksRunning;

    public TaskMetrics(MeterRegistry registry) {
        this.taskCreated = registry.counter("sec.task.created");
        this.taskSuccess = registry.counter("sec.task.success");
        this.taskFailed = registry.counter("sec.task.failed");
        this.taskDuration = registry.timer("sec.task.duration");
        this.tasksRunning = Gauge.builder("sec.task.running", this, TaskMetrics::countRunning)
            .strongReference(true).register(registry);
    }
}
```

**Step 4: Create .env.example (secrets never committed)**

```bash
# PostgreSQL
POSTGRES_URL=jdbc:postgresql://localhost:5432/bigdata_sec
POSTGRES_USER=secops
POSTGRES_PASSWORD=changeme

# Elasticsearch
ES_HOSTS=http://localhost:9200
ES_USERNAME=elastic
ES_PASSWORD=changeme

# Claude API
CLAUDE_API_KEY=sk-ant-xxx
CLAUDE_MODEL=claude-sonnet-4-20250514

# HDFS
HDFS_NAMENODE=hdfs://namenode:8020
HDFS_BASE_PATH=/data/sec

# Spark
SPARK_MASTER=yarn
SPARK_EXECUTORS=8
SPARK_EXECUTOR_MEMORY=8g
```

**Step 5: Add Grafana dashboard JSON for task monitoring**

```json
{
  "title": "SOC Task Overview",
  "panels": [
    {"title": "Task Creation Rate", "type": "timeseries", "target": "sec.task.created"},
    {"title": "Task Success/Fail Rate", "type": "timeseries", "target": "sec.task.success"},
    {"title": "Running Tasks", "type": "stat", "target": "sec.task.running"},
    {"title": "Task Duration P99", "type": "timeseries", "target": "sec.task.duration.percentile"}
  ]
}
```

**Step 6: Add Prometheus alert rules**

```yaml
groups:
  - name: sec-tasks
    rules:
      - alert: TaskFailureRateHigh
        expr: rate(sec_task_failed_total[5m]) > 0.1
        for: 5m
        labels: { severity: critical }
        annotations: { summary: "Task failure rate > 10% in last 5 minutes" }
      - alert: TaskStuckRunning
        expr: sec_task_running > 0 and (time() - max by (task_id) (sec_task_duration_seconds_max)) > 7200
        labels: { severity: warning }
        annotations: { summary: "Task running > 2 hours without completion" }
```

**Step 7: Commit**

```bash
git add bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/observability/
git add deploy/grafana/ .env.example
git commit -m "feat: add Micrometer metrics, Prometheus alerts, Grafana dashboard, env secrets"

```

---

## Phase 1: Big Data Computing — Spark Pipeline Framework

### Task 1.1: Core Pipeline Stage Abstractions

**Files:**
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/pipeline/PipelineStage.scala`
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/pipeline/PipelineContext.scala`
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/pipeline/PipelineResult.scala`
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/pipeline/DefaultStages.scala`
- Test: `bigdata-sec-spark/src/test/scala/com/bigdata/sec/spark/pipeline/PipelineStageSpec.scala`

**Step 1: Define PipelineStage trait**

```scala
package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.{Dataset, Row, SparkSession}

trait PipelineStage {
  def name: String
  def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult
  def maxRetries: Int = 3
  def checkpointable: Boolean = true
}
```

**Step 2: Define PipelineContext**

```scala
package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.SparkSession
import com.bigdata.sec.spark.output.HdfsPathBuilder

case class PipelineContext(
  spark: SparkSession,
  taskId: Long,
  indexType: String,
  basePath: String,
  params: Map[String, String],
  stageIndex: Int = 0
) {
  def stagePath(stage: String): String =
    HdfsPathBuilder.intermediateOutput(basePath, taskId, stage)
}
```

**Step 3: Define PipelineResult**

```scala
package com.bigdata.sec.spark.pipeline

import org.apache.spark.sql.Dataset
import org.apache.spark.sql.Row

case class PipelineResult(
  data: Option[Dataset[Row]],
  rowCount: Long,
  error: Option[String] = None,
  checkpointPath: Option[String] = None
)
```

**Step 4: Implement default stages (LogIngestStage, FieldNormalizeStage, RuleMatchStage)**

**Step 5: Write unit test for stage composition**

**Step 6: Commit**

```bash
git add bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/pipeline/
git add bigdata-sec-spark/src/test/scala/com/bigdata/sec/spark/pipeline/
git commit -m "feat: add pipeline stage abstractions with 6 default stages"

```

---

### Task 1.2: Pipeline Orchestrator (with Zero-Row Detection)

**D4 implemented: Zero-row detection after each stage.**
If a stage produces 0 rows, the orchestrator emits a metric + alert and
either aborts (configurable) or logs a warning and continues. Prevents
silent empty data propagation to downstream stages.

**Files:**
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/pipeline/PipelineOrchestrator.scala`
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/pipeline/PipelineConfig.scala`
- Test: `bigdata-sec-spark/src/test/scala/com/bigdata/sec/spark/pipeline/PipelineOrchestratorSpec.scala`

**Step 1: Define PipelineConfig (DSL for stage declaration)**

```scala
case class PipelineConfig(
  stages: List[PipelineStage],
  parallelStages: List[List[PipelineStage]] = Nil,
  onFailure: FailureStrategy = RetryOnFailure,
  onZeroRows: ZeroRowStrategy = AbortOnZeroRows,
  checkpointDir: Option[String] = None
)

sealed trait FailureStrategy
case object RetryOnFailure extends FailureStrategy
case object SkipOnFailure extends FailureStrategy
case object AbortOnFailure extends FailureStrategy

sealed trait ZeroRowStrategy
case object AbortOnZeroRows extends ZeroRowStrategy
case object WarnOnZeroRows extends ZeroRowStrategy
case object SkipOnZeroRows extends ZeroRowStrategy
```

**Step 2: Implement Orchestrator with zero-row detection**

```scala
class PipelineOrchestrator {
  def execute(ctx: PipelineContext, config: PipelineConfig): List[PipelineResult] = {
    val stages = config.stages.zipWithIndex
    stages.foldLeft(List.empty[PipelineResult]) { case (results, (stage, idx)) =>
      val lastData = results.lastOption.flatMap(_.data)
      val updatedCtx = ctx.copy(stageIndex = idx)
      val result = attemptStage(stage, updatedCtx, lastData)

      // D4: Zero-row detection
      result.data.foreach { ds =>
        val count = ds.count()
        if (count == 0) {
          val msg = s"Stage ${stage.name} produced 0 rows"
          config.onZeroRows match {
            case AbortOnZeroRows =>
              return results :+ result.copy(error = Some(msg))
            case WarnOnZeroRows => 
              println(s"WARN: $msg — continuing")
            case SkipOnZeroRows => // skip silently
          }
        }
      }

      result.error match {
        case Some(e) if config.onFailure == AbortOnFailure =>
          return results :+ result
        case _ => results :+ result
      }
    }
  }
}
```

**Step 3: Implement retry+checkpoint logic**

- Stage-level retry up to `stage.maxRetries` with exponential backoff
- Checkpoint to HDFS after each `checkpointable` stage (parquet + Snappy)
- On resume: skip completed checkpointed stages, continue from failed

**Step 4: Implement stage-level metrics (duration, row in/out)**

```scala
case class StageMetrics(
  stageName: String,
  inputRows: Long,
  outputRows: Long,
  durationMs: Long,
  error: Option[String]
)
```

**Step 5: Write tests for serial/parallel execution, retry, abort, zero-row abort**

**Step 6: Commit**

```bash
git commit -m "feat: add pipeline orchestrator with retry/checkpoint/zero-row detection"

```

---

### Task 1.3: Spark Mining Job Entry Point (with Cleanup + Shuffle Config)

**Files:**
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/jobs/LogMiningJob.scala`
- Create: `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/jobs/DeltaMiningJob.scala`
- Test: `bigdata-sec-spark/src/test/scala/com/bigdata/sec/spark/jobs/LogMiningJobSpec.scala`

**Step 1: Implement LogMiningJob (with SparkSession cleanup)**

Key additions vs original: (a) `spark.stop()` in finally block to prevent
executor leaks in YARN, (b) `spark.sql.shuffle.partitions` configurable per
task via params, (c) speculative execution disabled for HDFS output
idempotency (use Overwrite mode).

```scala
object LogMiningJob {
  def main(args: Array[String]): Unit = {
    val parser = new scopt.OptionParser[JobConfig]("LogMiningJob") { ... }
    parser.parse(args, JobConfig()) match {
      case Some(config) =>
        var spark: SparkSession = null
        try {
          spark = SparkSession.builder()
            .appName(s"LogMining-${config.taskId}")
            .config("spark.sql.adaptive.enabled", "true")
            .config("spark.sql.adaptive.coalescePartitions.enabled", "true")
            .config("spark.sql.adaptive.skewJoin.enabled", "true")
            .config("spark.sql.shuffle.partitions", config.shufflePartitions.getOrElse(200))
            .config("spark.speculation", "false")
            .config("spark.sql.adaptive.advisoryPartitionSizeInBytes", "64m")
            .enableHiveSupport()
            .getOrCreate()
          val pipeline = buildPipeline(config)
          val orchestrator = new PipelineOrchestrator()
          orchestrator.execute(PipelineContext(spark, ...), pipeline)
        } finally {
          if (spark != null) spark.stop()  // release YARN containers
        }
      case None => sys.exit(1)
    }
  }
}
```

**Step 2: Implement Spark adaptive optimization configs**

- `spark.sql.adaptive.enabled=true`
- `spark.sql.adaptive.skewJoin.enabled=true`
- `spark.sql.adaptive.coalescePartitions.enabled=true`
- `spark.sql.adaptive.advisoryPartitionSizeInBytes=64m` — prevent small files
- `spark.sql.shuffle.partitions` — configurable per task (default 200)
- `spark.speculation=false` — avoid duplicate HDFS output
- `spark.shuffle.service.enabled=true`

**Step 3: Commit**

```bash
git commit -m "feat: add LogMiningJob with SparkSession cleanup and shuffle tuning"

```

---

## Phase 2: ES Retrieval Layer

### Task 2.1: ES Index Management Service

**Files:**
- Create: `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/EsIndexManager.java`
- Create: `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/EsClientFactory.java`
- Test: `bigdata-sec-core/bigdata-sec-common/src/test/java/com/bigdata/sec/common/es/EsIndexManagerTest.java`

**Step 1: Implement ES client factory with connection pooling**

```java
public class EsClientFactory {
    private static final RestClient restClient;
    
    public static RestHighLevelClient createClient(String hosts) {
        HttpHost[] httpHosts = Arrays.stream(hosts.split(","))
            .map(h -> HttpHost.create(h.trim()))
            .toArray(HttpHost[]::new);
        return new RestHighLevelClient(
            RestClient.builder(httpHosts)
                .setRequestConfigCallback(b -> b.setConnectTimeout(10000).setSocketTimeout(60000))
                .setMaxRetryTimeoutMillis(300000)
        );
    }
}
```

**Step 2: Implement index lifecycle management (create template, rollover, ILM)**

**Step 3: Write unit test**

**Step 4: Commit**

```bash
git commit -m "feat: add ES index management service with ILM support"

```

---

### Task 2.2: Delta Incremental Mining Algorithm (Persistent Tracker + Scroll + Circuit Breaker)

**D5/D6/D7 implemented:**
- D5: Tracker state persisted to PostgreSQL `task_execution.es_delta_cursor` column
- D6: Use ES PIT + search_after for full traversal (no 10k limit)
- D7: Resilience4j circuit breaker + bounded thread pool with caller-runs policy
- All queries have explicit 60s timeout

**Files:**
- Create: `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningTracker.java`
- Create: `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/es/delta/DeltaMiningExecutor.java`
- Test: `bigdata-sec-core/bigdata-sec-common/src/test/java/com/bigdata/sec/common/es/delta/DeltaMiningExecutorTest.java`

**Step 1: Add Resilience4j + ES client v8 dependencies**

```xml
<dependency>
    <groupId>io.github.resilience4j</groupId>
    <artifactId>resilience4j-circuitbreaker</artifactId>
    <version>2.2.0</version>
</dependency>
<dependency>
    <groupId>co.elastic.clients</groupId>
    <artifactId>elasticsearch-java</artifactId>
    <version>8.11.0</version>
</dependency>
```

**Step 2: Implement DeltaMiningTracker (PostgreSQL-backed)**

```java
@Component
public class DeltaMiningTracker {
    private final JdbcTemplate jdbc;

    public DeltaMiningTracker(DataSource ds) {
        this.jdbc = new JdbcTemplate(ds);
    }

    // D5: Persisted to PostgreSQL — survives JVM restart
    public Instant getLastRun(String index, Long taskConfigId) {
        String sql = "SELECT es_delta_cursor FROM task_execution " +
                     "WHERE task_config_id = ? AND status = 'SUCCESS' " +
                     "ORDER BY finished_at DESC LIMIT 1";
        return jdbc.query(sql, (rs) -> {
            if (rs.next()) {
                Timestamp ts = rs.getTimestamp("es_delta_cursor");
                return ts != null ? ts.toInstant() : null;
            }
            return null;
        }, taskConfigId);
    }

    public void recordRun(String index, Long taskConfigId, Instant cursor) {
        jdbc.update("UPDATE task_execution SET es_delta_cursor = ? " +
                     "WHERE id = ?", Timestamp.from(cursor), taskConfigId);
    }

    // D6: Use PIT (Point-in-Time) + search_after for complete traversal
    public SearchRequest buildDeltaRequest(String pitId, Instant since) {
        return SearchRequest.of(s -> s
            .pit(p -> p.id(pitId).keepAlive("5m"))
            .query(q -> q.range(r -> r.field("@timestamp").gte(since.toString())))
            .sort(so -> so.field(f -> f.field("@timestamp").order(SortOrder.Asc)))
            .size(5000));
    }
}
```

**Step 3: Implement DeltaMiningExecutor (with circuit breaker)**

```java
@Component
public class DeltaMiningExecutor {
    // D7: Bounded queue + explicit rejection policy
    private final ExecutorService threadPool = new ThreadPoolExecutor(
        4, 8, 60L, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(100),  // bounded queue
        new ThreadPoolExecutor.CallerRunsPolicy()  // backpressure
    );

    // D7: Circuit breaker — opens after 50% failure rate in 20 calls
    private final CircuitBreaker circuitBreaker = CircuitBreaker.of("es-mining",
        CircuitBreakerConfig.custom()
            .failureRateThreshold(50)
            .slidingWindowSize(20)
            .minimumNumberOfCalls(5)
            .permittedNumberOfCallsInHalfOpenState(3)
            .waitDurationInOpenState(Duration.ofSeconds(30))
            .build());

    @Autowired private DeltaMiningTracker tracker;
    @Autowired private ElasticsearchClient esClient;

    public List<SearchHit> executeDeltaMine(String index, Long taskConfigId) {
        return circuitBreaker.executeSupplier(() -> {
            Instant since = tracker.getLastRun(index, taskConfigId);
            if (since == null) since = Instant.EPOCH;  // first run: full scan

            // Open PIT
            OpenPointInTimeResponse pit = esClient.openPointInTime(
                r -> r.index(index).keepAlive("5m"));
            String pitId = pit.id();

            try {
                List<SearchHit> allHits = new ArrayList<>();
                List<SortValues> searchAfter = null;

                // Scroll through all matching docs (D6: no 10k limit)
                while (true) {
                    SearchRequest req = tracker.buildDeltaRequest(pitId, since);
                    if (searchAfter != null) req = req.searchAfter(searchAfter);

                    SearchResponse<SearchHit> resp = esClient.search(req, SearchHit.class);
                    List<Hit> hits = resp.hits().hits();
                    if (hits.isEmpty()) break;

                    allHits.addAll(hits.stream().map(Hit::source).toList());
                    searchAfter = hits.get(hits.size() - 1).sort();
                }
                return allHits;
            } finally {
                esClient.closePointInTime(r -> r.id(pitId));
            }
        });
    }
}
```

**Step 4: Commit**

```bash
git commit -m "feat: add ES delta mining with PostgreSQL-backed tracker, PIT scroll, circuit breaker"

```

---

### Task 2.3: Evidence Compression Bundle

**Files:**
- Create: `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/evidence/EvidenceBundleCompressor.java`
- Create: `bigdata-sec-core/bigdata-sec-common/src/main/java/com/bigdata/sec/common/evidence/EvidenceFieldFilter.java`
- Test: `bigdata-sec-core/bigdata-sec-common/src/test/java/com/bigdata/sec/common/evidence/EvidenceBundleCompressorTest.java`

**Step 1: Define field filter rules — keep only investigation-critical fields**

```java
public class EvidenceFieldFilter {
    private static final Set<String> CORE_FIELDS = Set.of(
        "@timestamp", "device_id", "event_type", "risk_level",
        "src_ip", "dst_ip", "src_port", "dst_port", "protocol",
        "user_name", "process_name", "process_id", "file_path", "file_hash"
    );
    private static final Set<String> DEDUP_FIELDS = Set.of("raw_log", "message");
    
    public Map<String, Object> filter(Map<String, Object> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        CORE_FIELDS.forEach(f -> {
            if (source.containsKey(f)) result.put(f, source.get(f));
        });
        // Dedup: hash raw_log/message, store only unique ones
        return result;
    }
}
```

**Step 2: Implement GZip-based evidence bundler with Parquet output**

```java
public class EvidenceBundleCompressor {
    public void compressToParquet(List<Map<String, Object>> records, String hdfsPath) {
        // Use Spark DataFrame to write compressed Parquet to HDFS
        // Column pruning + Snappy compression + row-group sizing
    }
    
    public Path buildBundlePath(String basePath, Long taskId, String indexType) {
        return new Path(HdfsPathBuilder.evidenceBundle(basePath, taskId, indexType));
    }
}
```

**Step 3: Commit**

```bash
git commit -m "feat: add evidence compression bundle with field filtering and Parquet output"

```

---

## Phase 3: Backend Service Layer

### Task 3.1: Spring Boot API Scaffold (with Idempotency Key)

**D8 implemented: POST /api/v1/tasks accepts `Idempotency-Key` header.**
Duplicate keys within 24h return the existing task ID without creating a new
one. Key is stored in a `task_idempotency` table (TTL 24h via scheduled
cleanup).

**Files:**
- Create: `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/SecApplication.java`
- Create: `bigdata-sec-core/bigdata-sec-api/src/main/resources/application.yml`
- Create: `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/TaskController.java`
- Create: `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/ReportController.java`
- Create: `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/config/IdempotencyInterceptor.java`
- Create: `sql/V5__task_idempotency.sql`

**Step 1: Add idempotency DDL**

```sql
CREATE TABLE task_idempotency (
    idempotency_key VARCHAR(64) PRIMARY KEY,
    task_config_id  BIGINT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_idempotency_ttl ON task_idempotency(created_at)
    WHERE created_at < now() - INTERVAL '24 hours';
```

**Step 2: Create idempotency interceptor**

```java
@Component
public class IdempotencyInterceptor implements HandlerInterceptor {
    @Autowired private JdbcTemplate jdbc;

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String key = req.getHeader("Idempotency-Key");
        if (key == null || !req.getMethod().equals("POST")) return true;

        Long existing = jdbc.query(
            "SELECT task_config_id FROM task_idempotency WHERE idempotency_key = ?",
            (rs) -> rs.next() ? rs.getLong(1) : null, key);
        if (existing != null) {
            res.setStatus(HttpStatus.OK.value());
            res.getWriter().write("{\"id\": " + existing + "}");
            return false;
        }
        return true;
    }
}
```

**Step 3: Create application entry point**

```java
@SpringBootApplication(scanBasePackages = "com.bigdata.sec")
@EnableAsync
public class SecApplication {
    public static void main(String[] args) {
        SpringApplication.run(SecApplication.class, args);
    }
}
```

**Step 4: Define REST endpoints**

```java
@RestController
@RequestMapping("/api/v1/tasks")
public class TaskController {
    @PostMapping
    public ResponseEntity<Long> createTask(
            @RequestBody CreateTaskRequest req,
            @RequestHeader("Idempotency-Key") Optional<String> idempotencyKey);
    @PostMapping("/{id}/start")
    public ResponseEntity<Void> startTask(@PathVariable Long id);
    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancelTask(@PathVariable Long id);
    @GetMapping("/{id}")
    public ResponseEntity<TaskVO> getTask(@PathVariable Long id);
    @GetMapping
    public ResponseEntity<Page<TaskVO>> listTasks(@RequestParam int page, @RequestParam int size);
}
```

**Step 5: Commit**

```bash
git commit -m "feat: add Spring Boot API with Idempotency-Key support"

```

---

### Task 3.2: Async Task State Machine (Timeout + Cancel Kills Spark)

**D9 implemented: Timeout transitions.**
RUNNING → FAILED after 2h (ScheduledExecutorService checks every 5min).
AI_PENDING → FAILED after 30min. On timeout: emit `sec.task.timeout` metric.

**D10 implemented: Cancel kills Spark/YARN job.**
Cancel from RUNNING calls `spark.cancel()` if SparkSession is available,
or `yarn application -kill <appId>` via REST API. State goes CANCELLED.

**Files:**
- Create: `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskStateMachine.java`
- Create: `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskOrchestrator.java`
- Create: `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskTimeoutWatcher.java`
- Create: `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/SparkJobKiller.java`
- Test: `bigdata-sec-core/bigdata-sec-service/src/test/java/com/bigdata/sec/service/task/TaskStateMachineTest.java`

**Step 1: Define state transitions (with CANCELLED from RUNNING)**

```java
public enum TaskState {
    PENDING, QUEUED, RUNNING, AI_PENDING, SUCCESS, FAILED, CANCELLED;
    
    public boolean canTransitionTo(TaskState target) {
        return switch (this) {
            case PENDING -> target == QUEUED || target == CANCELLED;
            case QUEUED -> target == RUNNING || target == CANCELLED;
            case RUNNING -> target == AI_PENDING || target == SUCCESS || target == FAILED || target == CANCELLED;
            case AI_PENDING -> target == SUCCESS || target == FAILED;
            default -> false;
        };
    }
}
```

**Step 2: Implement SparkJobKiller (D10 — kill YARN app)**

```java
@Component
public class SparkJobKiller {
    @Value("${yarn.resource-manager.url}") private String rmUrl;

    public void killByAppId(String appId) {
        // YARN REST API: PUT /ws/v1/cluster/apps/{appId}/state
        RestTemplate rest = new RestTemplate();
        HttpEntity<String> req = new HttpEntity<>("{\"state\": \"KILLED\"}",
            createAuthHeaders());
        rest.put(rmUrl + "/ws/v1/cluster/apps/" + appId + "/state", req);
    }

    public void killByTaskId(Long taskId, String sparkMaster) {
        if (sparkMaster.startsWith("local")) return;  // local mode — no kill needed
        // Spark REST API: POST /applications/{appId}/kill
        // Or fallback: YARN command via SSH
    }
}
```

**Step 3: Implement TaskTimeoutWatcher (D9 — scheduled timeout check)**

```java
@Component
public class TaskTimeoutWatcher {
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
    private static final Duration RUNNING_TIMEOUT = Duration.ofHours(2);
    private static final Duration AI_PENDING_TIMEOUT = Duration.ofMinutes(30);

    @PostConstruct
    public void start() {
        scheduler.scheduleAtFixedRate(this::checkTimeouts, 5, 5, TimeUnit.MINUTES);
    }

    public void checkTimeouts() {
        // SELECT * FROM task_execution WHERE status = 'RUNNING'
        //   AND started_at < now() - INTERVAL '2 hours' -> FAILED + alert
        // SELECT * FROM task_execution WHERE status = 'AI_PENDING'
        //   AND started_at < now() - INTERVAL '30 minutes' -> FAILED + alert
    }
}
```

**Step 4: Implement async orchestrator with @Async**

```java
@Service
public class TaskOrchestrator {
    @Async("taskExecutor")
    public CompletableFuture<Long> executeTask(Long taskConfigId) {
        // 1. Create execution record (PENDING → QUEUED)
        // 2. Submit Spark job or ES delta query
        // 3. Record YARN appId in task_execution.pipeline_id
        // 4. Update status RUNNING
        // 5. On completion: AI_PENDING or SUCCESS/FAILED
        // 6. If AI_PENDING, trigger AI Agent
        // 7. On error: record error_message + FAILED
        return CompletableFuture.completedFuture(executionId);
    }
}
```

**Step 5: Commit**

```bash
git commit -m "feat: add async task state machine with timeout watcher and Spark kill"

```

---

### Task 3.3: Python Service — Lightweight Processing

**Files:**
- Create: `bigdata-sec-python/bigdata_sec/preprocessing/log_normalizer.py`
- Create: `bigdata-sec-python/bigdata_sec/rules/threat_rule_engine.py`
- Create: `bigdata-sec-python/tests/test_log_normalizer.py`
- Create: `bigdata-sec-python/tests/test_threat_rule_engine.py`

**Step 1: Implement log normalizer**

```python
import json
from datetime import datetime
from typing import Dict, Any

class LogNormalizer:
    FIELD_MAPPINGS = {
        "timestamp": "@timestamp",
        "host": "hostname",
        "source_ip": "src_ip",
        "dest_ip": "dst_ip",
        "source_port": "src_port",
        "dest_port": "dst_port",
        "user": "user_name",
        "action": "event_type",
        "severity": "risk_level",
    }

    def normalize(self, raw_log: Dict[str, Any]) -> Dict[str, Any]:
        normalized = {}
        for src_key, dst_key in self.FIELD_MAPPINGS.items():
            if src_key in raw_log:
                normalized[dst_key] = raw_log[src_key]
        if "@timestamp" not in normalized and "timestamp" in raw_log:
            normalized["@timestamp"] = raw_log["timestamp"]
        return normalized
```

**Step 2: Implement rule engine**

```python
class ThreatRule:
    def __init__(self, rule_id: str, condition: Dict, risk_level: str):
        self.rule_id = rule_id
        self.condition = condition
        self.risk_level = risk_level
    
    def match(self, log: Dict[str, Any]) -> bool:
        # Example: {"field": "event_type", "op": "eq", "value": "BRUTE_FORCE"}
        field = self.condition["field"]
        op = self.condition["op"]
        value = self.condition["value"]
        log_val = log.get(field)
        if op == "eq": return log_val == value
        if op == "in": return log_val in value
        if op == "gt": return log_val is not None and log_val > value
        return False
```

**Step 3: Write tests**

**Step 4: Commit**

```bash
git add bigdata-sec-python/
git commit -m "feat: add Python log normalizer and threat rule engine"

```

---

## Phase 4: AI Agent Layer

### Task 4.1: Data Structurizer for LLM Input (with Truncation Audit)

**D11 implemented: Silent truncation is eliminated.**
The structurizer logs exact counts of: total events received, events after
dedup, events by risk level before truncation, events after truncation.
If CRITICAL/HIGH events are truncated, a WARN log + metric is emitted.

**Files:**
- Create: `bigdata-sec-python/bigdata_sec/agent/structurizer.py`
- Create: `bigdata-sec-python/bigdata_sec/agent/models.py`
- Create: `bigdata-sec-python/tests/test_structurizer.py`

**Step 1: Define data models**

```python
from dataclasses import dataclass, field
from typing import List, Optional

@dataclass
class SecurityEvent:
    timestamp: str
    device_id: str
    event_type: str
    risk_level: Optional[str]
    src_ip: Optional[str]
    dst_ip: Optional[str]
    user_name: Optional[str]
    raw_fields: dict = field(default_factory=dict)

@dataclass
class TruncationStats:
    total_received: int
    after_dedup: int
    by_risk: dict  # {"CRITICAL": 10, "HIGH": 25, "MEDIUM": 100, "LOW": 500}
    after_truncation: int
    high_risk_lost: int  # D11: explicitly track CRITICAL+HIGH dropped count

@dataclass
class StructuredInput:
    task_id: int
    index_type: str
    time_range: tuple[str, str]
    total_events: int
    events: List[SecurityEvent]
    truncation_stats: Optional[TruncationStats] = None
    cross_index_correlation: Optional[dict] = None
```

**Step 2: Implement structurizer (compress to AI token budget + audit)**

```python
import logging
logger = logging.getLogger(__name__)

class Structurizer:
    MAX_EVENTS_PER_BATCH = 500
    
    def structurize(
        self,
        raw_events: List[Dict],
        max_events: int = MAX_EVENTS_PER_BATCH
    ) -> StructuredInput:
        # 1. Parse raw events into SecurityEvent objects
        events = [self._parse(e) for e in raw_events]
        
        # 2. Deduplicate by (timestamp, device_id, event_type)
        seen = set()
        unique = []
        for e in events:
            key = (e.timestamp, e.device_id, e.event_type)
            if key not in seen:
                seen.add(key)
                unique.append(e)
        
        # 3. Count by risk level (D11: audit before truncation)
        by_risk = {"CRITICAL": 0, "HIGH": 0, "MEDIUM": 0, "LOW": 0}
        for e in unique:
            rl = e.risk_level or "LOW"
            if rl in by_risk:
                by_risk[rl] += 1
        
        # 4. Sort by risk_level descending, truncate
        risk_order = {"CRITICAL": 0, "HIGH": 1, "MEDIUM": 2, "LOW": 3}
        unique.sort(key=lambda e: risk_order.get(e.risk_level, 99))
        truncated = unique[:max_events]
        
        # 5. Log truncation stats (D11: never silent)
        stats = TruncationStats(
            total_received=len(raw_events),
            after_dedup=len(unique),
            by_risk=by_risk,
            after_truncation=len(truncated),
            high_risk_lost=max(0, by_risk.get("CRITICAL", 0) + by_risk.get("HIGH", 0) -
                               sum(1 for t in truncated if t.risk_level in ("CRITICAL", "HIGH")))
        )
        if stats.high_risk_lost > 0:
            logger.warning(
                f"Dropped {stats.high_risk_lost} CRITICAL/HIGH events due to truncation"
            )
        
        return StructuredInput(
            task_id=...,
            index_type=...,
            time_range=(...),
            total_events=len(truncated),
            events=truncated,
            truncation_stats=stats
        )
```

**Step 3: Commit**

```bash
git commit -m "feat: add data structurizer with truncation audit and high-risk preservation"

```

---

### Task 4.2: LLM Agent — Threat Analysis (Retry + Fallback + Review Gate)

**D12 implemented: LLM API call has retry (exponential backoff, 3 attempts).**
If all retries fail, the task transitions to `PENDING_MANUAL_REVIEW` state
(instead of FAILED) — the report is never silently lost. A new `PENDING_MANUAL_REVIEW`
state is added to the state machine (between AI_PENDING and FAILED).

**D13 implemented: Human review gate for CRITICAL threats.**
If the LLM analysis result has any CRITICAL threat, the task transitions to
`PENDING_MANUAL_REVIEW` instead of SUCCESS. Only explicit human confirmation
(via API) releases it to SUCCESS and generates the report.

**Files:**
- Create: `bigdata-sec-python/bigdata_sec/agent/llm_agent.py`
- Create: `bigdata-sec-python/bigdata_sec/agent/analyzer.py`
- Create: `bigdata-sec-python/tests/test_llm_agent.py`

**Step 1: Implement LLM Agent with retry + graceful degradation**

```python
import anthropic
import time
import logging
from typing import List, Optional

logger = logging.getLogger(__name__)

class LLMAgent:
    RETRY_MAX = 3
    RETRY_BACKOFF = [1, 4, 15]  # seconds

    def __init__(self, api_key: str, model: str = "claude-sonnet-4-20250514"):
        self.client = anthropic.Anthropic(api_key=api_key)
        self.model = model
    
    def analyze_threats(self, structured_input: StructuredInput) -> dict:
        prompt = self._build_prompt(structured_input)
        
        # D12: Retry with exponential backoff
        last_error = None
        for attempt in range(self.RETRY_MAX):
            try:
                response = self.client.messages.create(
                    model=self.model,
                    max_tokens=4096,
                    messages=[{"role": "user", "content": prompt}]
                )
                return self._parse_response(response.content[0].text)
            except (anthropic.RateLimitError, anthropic.APIError,
                    anthropic.APITimeoutError) as e:
                last_error = e
                if attempt < self.RETRY_MAX - 1:
                    wait = self.RETRY_BACKOFF[attempt]
                    logger.warning(f"LLM API attempt {attempt+1} failed, "
                                   f"retrying in {wait}s: {e}")
                    time.sleep(wait)
        
        # All retries exhausted — transition to PENDING_MANUAL_REVIEW
        logger.error(f"LLM API failed after {self.RETRY_MAX} attempts: {last_error}")
        return {"error": f"LLM unavailable: {last_error}",
                "fallback": True,
                "requires_manual_review": True}

    def _build_prompt(self, input: StructuredInput) -> str:
        return f"""You are a SOC security analyst. Analyze the following security events.

Task ID: {input.task_id}
Index Type: {input.index_type}
Time Range: {input.time_range[0]} to {input.time_range[1]}
Total Events: {input.total_events}

Events:
{self._format_events(input.events)}

Provide:
1. THREAT_SUMMARY: Brief overview of detected threats
2. ATTACK_CHAIN: Reconstructed attack path across events
3. RISK_ASSESSMENT: Risk level per threat (CRITICAL/HIGH/MEDIUM/LOW)
4. AFFECTED_ASSETS: List of affected devices/users
5. RECOMMENDATIONS: Actionable remediation steps"""
    
    def _parse_response(self, text: str) -> dict:
        import re
        result = {}
        sections = re.split(r'\n\d\.\s+', text)
        if len(sections) >= 2: result["THREAT_SUMMARY"] = sections[1].strip()
        if len(sections) >= 3: result["ATTACK_CHAIN"] = sections[2].strip()
        if len(sections) >= 4: result["RISK_ASSESSMENT"] = sections[3].strip()
        if len(sections) >= 5: result["AFFECTED_ASSETS"] = sections[4].strip()
        if len(sections) >= 6: result["RECOMMENDATIONS"] = sections[5].strip()
        return result
```

**Step 2: Implement cross-index correlator**

```python
class CrossIndexCorrelator:
    def correlate(self, events_by_index: Dict[str, List[SecurityEvent]]) -> dict:
        # Correlate by src_ip across host/network/app indices
        # Correlate by user_name across host/app indices
        # Build unified attack timeline
        pass
```

**Step 3: Implement analysis result checker (D13 — review gate)**

```python
class AnalysisResultChecker:
    def requires_review(self, analysis_result: dict) -> bool:
        """D13: Any CRITICAL threat triggers human review gate."""
        if analysis_result.get("fallback"):
            return True  # LLM unavailable — always needs review
        risk = analysis_result.get("RISK_ASSESSMENT", "")
        if "CRITICAL" in risk.upper():
            return True
        return False
    
    def get_task_state(self, analysis_result: dict) -> str:
        if self.requires_review(analysis_result):
            return "PENDING_MANUAL_REVIEW"
        return "SUCCESS"
```

**Step 4: Commit**

```bash
git commit -m "feat: add LLM Agent with retry/fallback and CRITICAL threat review gate"

```

---

### Task 4.3: Automated Security Report Generation

**Files:**
- Create: `bigdata-sec-python/bigdata_sec/report/report_generator.py`
- Create: `bigdata-sec-python/bigdata_sec/report/templates/markdown_template.py`
- Create: `bigdata-sec-python/tests/test_report_generator.py`

**Step 1: Implement report generator**

```python
class ReportGenerator:
    def generate(self, analysis_result: dict, task_info: dict) -> dict:
        report = {
            "title": f"Security Analysis Report - {task_info['task_name']}",
            "generated_at": datetime.utcnow().isoformat(),
            "task_id": task_info["task_id"],
            "summary": analysis_result.get("THREAT_SUMMARY", ""),
            "attack_chain": analysis_result.get("ATTACK_CHAIN", []),
            "risk_assessment": analysis_result.get("RISK_ASSESSMENT", []),
            "affected_assets": analysis_result.get("AFFECTED_ASSETS", []),
            "evidence_count": task_info.get("evidence_count", 0),
            "recommendations": analysis_result.get("RECOMMENDATIONS", []),
        }
        return report
```

**Step 2: Implement markdown template**

```python
MARKDOWN_TEMPLATE = """# {title}

**Generated:** {generated_at}
**Task:** {task_id}

## Summary
{summary}

## Attack Chain
{attack_chain}

## Risk Assessment
{risk_assessment}

## Recommendations
{recommendations}
"""
```

**Step 3: Commit**

```bash
git commit -m "feat: add automated security report generation with markdown output"

```

---

## Phase 5: Integration & Deployment

### Task 5.1: End-to-End Integration Test (Local Spark Mode)

**D14 implemented: Spark local mode config.**
All Spark jobs accept `spark.master=local[*]` for local dev. The
configuration is loaded from `application.yml` profile-specific settings
(`dev` → local, `prod` → yarn). Docker Compose does not need Hadoop/YARN.

**Files:**
- Create: `bigdata-sec-core/bigdata-sec-api/src/test/java/com/bigdata/sec/api/integration/FullPipelineIntegrationTest.java`
- Create: `docker/docker-compose.yml`
- Create: `bigdata-sec-core/bigdata-sec-api/src/main/resources/application-dev.yml`

**Step 1: Create dev profile with local Spark**

```yaml
# application-dev.yml
spark:
  master: local[*]
  executor:
    instances: 1
    cores: 2
    memory: 2g
  shuffle:
    partitions: 10  # small for local dev

yarn:
  resource-manager:
    url: ""  # not used in local mode
```

**Step 2: Write integration test (SpringBootTest + Testcontainers)**

```java
@SpringBootTest
@Testcontainers
class FullPipelineIntegrationTest {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15");
    @Container
    static ElasticsearchContainer<?> es = new ElasticsearchContainer<>("elasticsearch:8.11.0");
    
    @Test
    void testCreateAndExecuteTask() {
        // 1. Create task config via API
        // 2. Start task execution
        // 3. Wait for completion
        // 4. Verify execution record state = SUCCESS
        // 5. Verify report generated in DB
    }
}
```

**Step 3: Update docker-compose for all services (including Prometheus)**

```yaml
version: '3.8'
services:
  postgres:
    image: postgres:15
    environment:
      POSTGRES_DB: bigdata_sec
      POSTGRES_USER: secops
      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD:-secops123}  # D3: env secret
    ports: ["5432:5432"]
    volumes: ["pg-data:/var/lib/postgresql/data"]

  elasticsearch:
    image: elasticsearch:8.11.0
    environment:
      ES_JAVA_OPTS: -Xms4g -Xmx4g
      discovery.type: single-node
    ports: ["9200:9200"]
    volumes: ["es-data:/usr/share/elasticsearch/data"]

  prometheus:
    image: prom/prometheus:latest
    ports: ["9090:9090"]
    volumes:
      - ./deploy/prometheus/prometheus.yml:/etc/prometheus/prometheus.yml

  grafana:
    image: grafana/grafana:latest
    ports: ["3000:3000"]
    environment:
      GF_SECURITY_ADMIN_PASSWORD: ${GRAFANA_PASSWORD:-admin}
    volumes:
      - ./deploy/grafana/dashboards:/etc/grafana/provisioning/dashboards

volumes:
  pg-data:
  es-data:
```

**Step 4: Commit**

```bash
git commit -m "test: add E2E test with local Spark mode, Prometheus, and Grafana"

```

---

### Task 5.2: Configuration & Deployment Scripts

**Files:**
- Create: `deploy/bin/submit-spark-job.sh`
- Create: `deploy/bin/init-es-templates.sh`
- Create: `deploy/conf/spark-defaults.conf`

**Step 1: Spark submission script**

```bash
#!/bin/bash
# submit-spark-job.sh — Submit LogMiningJob to YARN
spark-submit \
  --master yarn \
  --deploy-mode cluster \
  --class com.bigdata.sec.spark.jobs.LogMiningJob \
  --num-executors 8 \
  --executor-cores 4 \
  --executor-memory 8g \
  --conf spark.sql.adaptive.enabled=true \
  --conf spark.sql.adaptive.skewJoin.enabled=true \
  bigdata-sec-spark-assembly-1.0.0.jar \
  --taskId $1 --indexType $2 --basePath hdfs://namenode:8020/data/sec
```

**Step 2: ES template initialization script (includes ILM policy)**

```bash
#!/bin/bash
# Apply ILM policy
curl -X PUT "localhost:9200/_ilm/policy/security-lifecycle" \
  -H "Content-Type: application/json" -d @bigdata-sec-es/ilm/security-lifecycle.json

# Apply index templates
for mapping in bigdata-sec-es/mappings/*.json; do
  index_type=$(basename "$mapping" .json)
  curl -X PUT "localhost:9200/_index_template/${index_type}" \
    -H "Content-Type: application/json" -d @"$mapping"
done
```

**Step 3: Add Prometheus scraping config**

```yaml
# deploy/prometheus/prometheus.yml
scrape_configs:
  - job_name: 'bigdata-sec'
    metrics_path: '/actuator/prometheus'
    static_configs:
      - targets: ['localhost:8080']
        labels: { application: bigdata-sec-core }
  - job_name: 'spark'
    metrics_path: '/metrics/executors/prometheus'
    static_configs:
      - targets: ['localhost:4040']
        labels: { application: bigdata-sec-spark }
```

**Step 4: Commit**

```bash
git add deploy/
git commit -m "chore: add deployment scripts for Spark/ES/ILM/Prometheus"

```

---

## Summary: Phase Order & Dependencies

```
Phase 0: Scaffolding + Data Model (no deps)
    ↓
Phase 1: Spark Pipeline Framework (needs Phase 0 SBT+dirs)
    ↓
Phase 2: ES Retrieval Layer (needs Phase 0 Maven modules)
    ↓
Phase 3: Backend Service Layer (needs Phase 0,2 for ES client)
    ↓
Phase 4: AI Agent Layer (needs Phase 3 task state machine)
    ↓
Phase 5: Integration + Deployment (needs all above)
```

**Total: ~22 tasks, ~110 steps, ~15-18 dev days with all infrastructure.**

## Execution Decisions

| Decision | Choice | Rationale |
|----------|--------|-----------|
| Pipeline stage language | Scala | Spark-native, pattern matching for stage routing |
| Async task execution | Spring @Async + CompletableFuture | Lightweight, no extra broker needed (can add Kafka later) |
| Evidence storage format | Parquet + Snappy | Columnar, splittable, queryable via Spark |
| LLM integration | Anthropic Claude SDK | Native MCP support, structured output parsing |
| ES client | Elasticsearch Java API Client 8.x | RestHighLevelClient is deprecated; go with current API |

---

## CEO Review Decisions (HOLD SCOPE)

Following a rigorous plan review, the following 15 decisions were accepted and
are incorporated into the plan tasks below.

| # | Issue | Decision | Impact |
|---|-------|----------|--------|
| D1 | SQL migration strategy | Flyway versioned migrations | Phase 0, Task 0.2 amended |
| D2 | ES index lifecycle | ILM: 30d hot → 90d warm → delete 180d | Phase 0, Task 0.3 amended |
| D3 | Secrets management | Env vars + .env file (not committed) | Phase 0, Task 0.5 new |
| D4 | Empty data silent pass | Zero-row detection + alert/abort | Phase 1, Task 1.2 amended |
| D5 | Delta tracker in-memory loss | Persist lastRun to PostgreSQL | Phase 2, Task 2.2 amended |
| D6 | ES pagination truncation | Scroll/search_after for full traversal | Phase 2, Task 2.2 amended |
| D7 | ES thread pool no circuit breaker | Resilience4j circuit breaker + bounded queue | Phase 2, Task 2.2 amended |
| D8 | API no idempotency | Idempotency-Key header dedup | Phase 3, Task 3.1 amended |
| D9 | Task stuck no timeout | State machine timeout: RUNNING 2h, AI_PENDING 30min | Phase 3, Task 3.2 amended |
| D10 | Cancel doesn't kill Spark | spark.cancel() + yarn application -kill | Phase 3, Task 3.2 amended |
| D11 | AI input silent truncation | Log truncation stats + risk-priority preservation | Phase 4, Task 4.1 amended |
| D12 | LLM API no fallback | Retry + graceful degradation to PENDING_MANUAL_REVIEW | Phase 4, Task 4.2 amended |
| D13 | Critical threats auto-published | Human review gate for CRITICAL threats | Phase 4, Task 4.2 amended |
| D14 | Spark can't run locally | Local mode config (master=local[*]) | Phase 5, Task 5.1 amended |
| D15 | No monitoring or alerting | Micrometer + Prometheus + Grafana dashboards | Phase 0, Task 0.5 new; Phase 5 amended |
