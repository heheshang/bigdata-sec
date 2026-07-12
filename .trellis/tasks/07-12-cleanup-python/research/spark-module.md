# Research: bigdata-sec-spark Module

- **Query**: Thorough exploration of the Spark/Scala module: package structure, CLI entry point, pipeline, data flow, build system
- **Scope**: Internal (100% source inspection)
- **Date**: 2026-07-12

## Findings

---

### 1. Complete Package Structure

**Package base**: `com.bigdata.sec.spark`

```
bigdata-sec-spark/
├── pom.xml                          # Maven build (primary)
├── build.sbt                        # SBT build (alternative, minimal)
├── Dockerfile                       # Docker build for Spark image
└── src/
    ├── main/scala/com/bigdata/sec/spark/
    │   ├── jobs/
    │   │   └── LogMiningJob.scala       # CLI entry point + JobConfig case class
    │   ├── output/
    │   │   └── HdfsPathBuilder.scala    # HDFS path conventions
    │   └── pipeline/
    │       ├── PipelineStage.scala       # Trait: run(), maxRetries, checkpointable
    │       ├── PipelineContext.scala     # Case class: spark, taskId, indexType, basePath, params
    │       ├── PipelineConfig.scala      # Case class: stages list, failure/zero-row strategies
    │       ├── PipelineResult.scala      # Case class: data Option[Dataset[Row]], rowCount, error, checkpointPath
    │       ├── PipelineOrchestrator.scala # Stage executor with retry + zero-row handling
    │       └── DefaultStages.scala       # LogIngestStage, FieldNormalizeStage, RuleMatchStage
    └── test/scala/com/bigdata/sec/spark/
        ├── jobs/
        │   └── LogMiningJobSpec.scala           # 3 tests: parse args
        └── pipeline/
            ├── PipelineOrchestratorSpec.scala   # 5 tests: serial exec, zero-row, abort, retry
            └── PipelineStageSpec.scala          # 5 tests: field rename, rule filter, defaults
```

**Total**: 6 main source files (294 lines), 3 test files (277 lines)

---

### 2. LogMiningJob CLI Entry Point

**File**: `src/main/scala/com/bigdata/sec/spark/jobs/LogMiningJob.scala` (92 lines)

#### JobConfig case class (line 7-14)

```scala
case class JobConfig(
  taskId: Long = 0,
  indexType: String = "",
  sourcePath: String = "",
  basePath: String = "/data/sec",
  shufflePartitions: Int = 200,
  master: String = "yarn"
)
```

#### Argument Parsing: `parseArgs()` (line 79-91)

Uses `args.sliding(2, 2)` to iterate key-value pairs. Supported flags:

| Flag | Field | Required? |
|---|---|---|
| `--taskId` | `config.taskId` | **Required** (exit if 0) |
| `--indexType` | `config.indexType` | **Required** |
| `--sourcePath` | `config.sourcePath` | Optional |
| `--basePath` | `config.basePath` | Optional (default: `/data/sec`) |
| `--shufflePartitions` | `config.shufflePartitions` | Optional (default: 200) |
| `--master` | `config.master` | Optional (default: `"yarn"`) |

#### Main flow (`main()`, line 20-77)

1. Parse args → `JobConfig`
2. Validate `taskId != 0` (fatal if missing)
3. Create `SparkSession` with AQE enabled:
   - `spark.sql.adaptive.enabled` = true
   - `spark.sql.adaptive.coalescePartitions.enabled` = true
   - `spark.sql.adaptive.skewJoin.enabled` = true
   - `spark.sql.shuffle.partitions` = configurable (default 200)
   - `spark.sql.adaptive.advisoryPartitionSizeInBytes` = 64m
   - `spark.speculation` = false
4. Build `PipelineContext(spark, taskId, indexType, basePath, params = Map("sourcePath" -> sourcePath))`
5. Build `PipelineConfig` with **3 serial stages**:
   ```scala
   stages = List(new LogIngestStage, new FieldNormalizeStage, new RuleMatchStage),
   onFailure = RetryOnFailure,
   onZeroRows = AbortOnZeroRows
   ```
6. Execute pipeline via `PipelineOrchestrator`
7. Log each result; exit code 2 if any stage errored
8. Always stop the Spark session in `finally`

---

### 3. PipelineOrchestrator

**File**: `src/main/scala/com/bigdata/sec/spark/pipeline/PipelineOrchestrator.scala` (86 lines)

#### `execute(ctx, config): List[PipelineResult]` (line 13-48)

- Iterates stages serially using `foldLeft`
- Each stage receives the **output `Dataset[Row]`** of the previous stage (or `None` for the first stage)
- After each stage:
  1. **Zero-row check**: if the stage produced 0 rows, applies the `onZeroRows` strategy:
     - `AbortOnZeroRows` → **halts immediately** (returns results so far)
     - `WarnOnZeroRows` → logs warning, continues
     - `SkipOnZeroRows` → silently continues
  2. **Checkpoint**: if `stage.checkpointable && data.isDefined && no error`, writes parquet to `HdfsPathBuilder.intermediateOutput(basePath, taskId, stageName)`
  3. **Error check**: if `onFailure == AbortOnFailure` and stage errored → halts

#### `attemptStage(stage, ctx, input, inputRowCount): PipelineResult` (line 50-85)

- Retry loop: up to `stage.maxRetries` attempts (default: 3)
- Backoff sequence: 1s, 5s, 15s, then capped at 30s
- Wraps `stage.run()` in `scala.util.Try`
- Returns `PipelineResult` with checkpointPath if checkpointable

---

### 4. All Pipeline Stages

#### Trait: `PipelineStage` (10 lines)

```scala
trait PipelineStage {
  def name: String
  def run(ctx: PipelineContext, input: Dataset[Row]): PipelineResult
  def maxRetries: Int = 3
  def checkpointable: Boolean = true
}
```

#### Stage 1: `LogIngestStage` (line 7-33 of DefaultStages.scala)

- **name**: `"log-ingest"`
- **Requires**: `params("sourcePath")` in PipelineContext
- **Logic**:
  - Detects format from file extension: `.json` / `.jsonl` → `"json"`, everything else → `"parquet"`
  - Reads via `spark.read.json(sourcePath)` or `spark.read.parquet(sourcePath)`
  - Returns `PipelineResult(data = df)`
- **Input**: First stage → receives `ctx.spark.emptyDataFrame` (ignored)

#### Stage 2: `FieldNormalizeStage` (line 35-66 of DefaultStages.scala)

- **name**: `"field-normalize"`
- **Column mapping**:
  | Source | Target |
  |---|---|
  | `timestamp` | `@timestamp` |
  | `src_ip` | `src_ip` (identity, no-op) |
  | `dst_ip` | `dst_ip` (identity, no-op) |
  | `src_port` | `src_port` (identity, no-op) |
  | `dst_port` | `dst_port` (identity, no-op) |
  | `protocol` | `protocol` (identity, no-op) |
  | `risk_level` | `risk_level` (identity, no-op) |
  | `event_type` | `event_type` (identity, no-op) |
  | `raw_message` | `raw_message` (identity, no-op) |
- **Logic**: Only renames columns that exist AND differ (`from != to`). Currently the only actual rename is `timestamp` → `@timestamp`.
- **Note**: The mapping appears to serve as a schema contract even where source==target; the identity entries document expected fields.

#### Stage 3: `RuleMatchStage` (line 68-80 of DefaultStages.scala)

- **name**: `"rule-match"`
- **Logic**: Simple filter: `df.filter(col("risk_level").isNotNull)` — removes rows where risk_level is null
- **Counts**: Logs `before` vs `after` counts

---

### 5. Data Flow: ES / JSON / Parquet → Pipeline → Output

```
ES Index
   │
   ▼
[External: Python script or Java DeltaMiningExecutor exports to Parquet/JSON]
   │
   ▼
sourcePath (HDFS/local path)
   │
   ├── /data/input/host_20240712.parquet
   ├── /data/input/network_20240712.json
   │
   ▼
LogMiningJob --sourcePath <path> --taskId <id> --indexType <type>
   │
   ├── SparkSession (with AQE)
   │
   ▼
PipelineOrchestrator.execute()
   │
   ├── [1] LogIngestStage ──→ spark.read.{json,parquet}(sourcePath)
   ├── [2] FieldNormalizeStage ──→ timestamp → @timestamp (identity renames for docs)
   ├── [3] RuleMatchStage ──→ filter risk_level IS NOT NULL
   │
   ▼
Results logged to console
Checkpoints written to HDFS (if checkpointable=true):
  {basePath}/intermediate/{yyyy/MM/dd}/task_{taskId}/{stageName}/*.parquet
```

**Important**: The current `LogMiningJob.main()` does NOT write a final output dataset — it only runs the pipeline stages and logs results. The final dataset is passed between stages in memory but is **not persisted to HDFS by LogMiningJob itself**. The checkpoint writes only happen for intermediate stages (every stage is checkpointable by default).

---

### 6. HdfsPathBuilder and Output Conventions

**File**: `src/main/scala/com/bigdata/sec/spark/output/HdfsPathBuilder.scala` (24 lines)

Three path generators, all using current date `yyyy/MM/dd`:

| Method | Pattern | Purpose |
|---|---|---|
| `miningOutput(basePath, taskId, indexType)` | `{basePath}/mining/{date}/task_{taskId}/{indexType}` | Final mining results |
| `evidenceBundle(basePath, taskId, indexType)` | `{basePath}/evidence/{date}/task_{taskId}/{indexType}` | Evidence bundles |
| `intermediateOutput(basePath, taskId, stage)` | `{basePath}/intermediate/{date}/task_{taskId}/{stage}` | Stage checkpoints (Parquet) |

**Default basePath**: `/data/sec`
**Example output paths** (with default basePath):
- Intermediate: `/data/sec/intermediate/2026/07/12/task_42/log-ingest/`
- Mining: `/data/sec/mining/2026/07/12/task_42/ids/`
- Evidence: `/data/sec/evidence/2026/07/12/task_42/ids/`

**Usage in code**:
- `PipelineContext.stagePath(stage)` → calls `HdfsPathBuilder.intermediateOutput(basePath, taskId, stage)` — used by `PipelineOrchestrator` for checkpoint writes
- `miningOutput` and `evidenceBundle` are defined but **NOT used anywhere in the current Scala code** — they exist for external consumers (Python, Java service)

---

### 7. BloomFilter / Dedup Logic

**There is NO BloomFilter or dedup logic in the Scala/Spark module.**

All BloomFilter/dedup logic lives in the **Python module**:
- `bigdata-sec-python/bigdata_sec/agent/structurizer.py` — dedup within agent context batches
- `bigdata-sec-python/benchmark/benchmark_bloom_filter.py` — standalone benchmark using `pybloom-live`
- `bigdata-sec-python/bigdata_sec/agent/models.py` — `after_dedup: int` field in stats model

The Spark pipeline does not perform any deduplication across its stages.

---

### 8. Build System

#### Primary: Maven (pom.xml, 122 lines)

| Property | Value |
|---|---|
| Parent POM | `com.bigdata.sec:bigdata-sec:1.0.0-SNAPSHOT` (pom packaging) |
| Artifact | `bigdata-sec-spark` (jar) |
| Scala version | 2.12.18 |
| Scala major | 2.12 |
| Spark version | 3.5.0 (provided scope) |
| Java version | 17 |
| Jackson | 2.15.2 (bundled in shaded jar) |
| ScalaTest | 3.2.17 (test scope) |
| SLF4J simple | 2.0.9 (test scope) |

**Build plugins**:
1. **scala-maven-plugin** (4.8.1) — compiles `.scala` files, with JVM exports for JDK 17
2. **maven-surefire-plugin** — runs `*Spec.scala`, `*Test.scala` tests, with same JVM exports
3. **maven-shade-plugin** (3.5.1) — builds uber-jar, only includes `jackson-core` (Spark is `provided`)

**Parent POM** (`/Users/ssk/Documents/project/personal/ai/bigdata-sec/pom.xml`):
- Modules: `bigdata-sec-core`, `bigdata-sec-spark`
- Java 17, Spring Boot 3.2.0

#### Secondary: SBT (build.sbt, 9 lines)

- Minimal: name, version, scalaVersion, 3 dependencies (spark-core, spark-sql, scalatest)
- **No assembly plugin** — SBT config is incomplete/bare-minimum

---

### 9. Assembly / Jar Building

#### Maven Shade Plugin (pom.xml lines 96-119)

- Goal: `shade` bound to `package` phase
- Main class: `com.bigdata.sec.spark.jobs.LogMiningJob`
- Artifact includes: only `jackson-core` (all other deps are `provided` by Spark runtime)
- **Output**: `target/bigdata-sec-spark-1.0.0-SNAPSHOT.jar` (73 KB on disk)

#### Dockerfile (`Dockerfile`, 15 lines)

- **Stage 1**: `maven:3.9-eclipse-temurin-17` builder
  - Copies `pom.xml` at root + spark module, runs `mvn clean package -pl bigdata-sec-spark -am -DskipTests`
- **Stage 2**: `bitnami/spark:3.5` runtime
  - Copies shaded jar to `/opt/bitnami/spark/app/app.jar`
  - Default SPARK_MASTER=`local[*]`
  - Entrypoint: `spark-submit --master "${SPARK_MASTER}" --class "com.bigdata.sec.spark.jobs.LogMiningJob" /opt/bitnami/spark/app/app.jar`

**Notable**: `-am` (also-make) ensures the parent POM is resolved. The Docker build happens from the **project root** (not the spark subdirectory), which is why it copies `pom.xml` then `bigdata-sec-spark/pom.xml` + source.

---

### 10. How Results Are Written Back / Picked Up

The current spark module's **LogMiningJob does not write final results to HDFS**. Here's the complete chain:

#### What the Spark job actually does:
1. Reads source data (JSON/Parquet) from `sourcePath`
2. Runs 3 pipeline stages in memory
3. Writes **intermediate checkpoints** to `{basePath}/intermediate/{date}/task_{taskId}/{stageName}/` (Parquet)
4. Logs row counts and errors
5. Exits with code 0 (success) or 2 (error)

#### How results flow to the larger system:

```
┌─────────────────────────────────────────────────────────────────────┐
│ bigdata-sec-core (Java/Spring Boot)                                 │
│                                                                     │
│ TaskOrchestrator                                                    │
│   │                                                                 │
│   ├── DeltaMiningExecutor.executeDeltaMine(index, taskId, execId)   │
│   │     └── Reads ES via ES client, calls Airflow REST API          │
│   │                                                                 │
│   └── AirflowClient.triggerDag("threat_hunt_pipeline", conf)        │
│         └── POST /api/v1/dags/threat_hunt_pipeline/dagRuns          │
│               conf: { taskId, indices, window_start,                │
│                       window_end, baseline_date, ... }              │
│                                                                     │
└──────────────┬──────────────────────────────────────────────────────┘
               │
               ▼
┌─────────────────────────────────────────────────────────────────────┐
│ bigdata-sec-python (Airflow DAG)                                    │
│                                                                     │
│ threat_hunt_pipeline.py                                             │
│                                                                     │
│ 1. parse_conf() ──→ validates required fields                       │
│ 2. build_mining_commands() ──→ generates spark-submit commands      │
│     for EACH index (NOT for the Scala job, but for                    │
│     mining_historical_diff.py — the Python PySpark script)          │
│ 3. BashOperator.expand() ──→ runs in parallel per index             │
│     spark-submit mining_historical_diff.py --index <idx> ...        │
│ 4. aggregate_check() ──→ checks output_dir/{index}/bundles/*.json   │
│ 5. callback_java_api() ──→ POST /api/v1/hunt/tasks/{id}/callback    │
│     with status=mining_done                                         │
│                                                                     │
└──────────────┬──────────────────────────────────────────────────────┘
               │
               ▼
┌─────────────────────────────────────────────────────────────────────┐
│ bigdata-sec-core (Java callback)                                    │
│                                                                     │
│ CallbackController.handleCallback(taskId, status)                   │
│   │                                                                 │
│   └── AgentBundleService ──→ reads bundles from HDFS                │
│         └── HdfsBundleReader ──→ parses bundle JSONs                │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
```

#### Key observation: The Scala LogMiningJob is NOT triggered by Airflow

The Airflow DAG (`threat_hunt_pipeline.py`) generates commands that call `spark-submit` on `mining_historical_diff.py` — a **PySpark** script (425 lines), NOT the Scala `LogMiningJob`. The Scala job appears to be:
- A **newer/alternative** pipeline implementation (Docker-ready, staged pipeline pattern)
- Or an **independent CLI tool** meant for manual/scheduled use outside the Airflow DAG

The `HdfsPathBuilder.miningOutput()` and `HdfsPathBuilder.evidenceBundle()` path generators are defined but **unused** in the Scala code — they suggest future integration where the Scala job would write results to `/data/sec/mining/...` and `/data/sec/evidence/...` for the Java service to pick up.

#### How the Java service picks up results (from the Python path):

1. Python Airflow generates bundle JSON files at `{output_dir}/{index}/bundles/*.json`
2. Airflow calls back to `CallbackController` at `/api/v1/hunt/tasks/{taskId}/callback?status=mining_done`
3. `AgentBundleService` processes agent bundles from the output directory
4. `HdfsBundleReader` reads and parses the bundle JSON files from HDFS

---

### Summary of Data Flow Architecture

```
ES Indices
    │
    ├── (via DeltaMiningExecutor → AirflowClient)
    │
    ▼
Airflow DAG: threat_hunt_pipeline
    │
    ├── parse_conf (struct validation)
    ├── parallel spark-submit per index (Python PySpark: mining_historical_diff.py)
    │       └── writes {output_dir}/{index}/bundles/*.json
    ├── aggregate_check (glob for bundle files)
    └── callback to Java API
            │
            ▼
    Java CallbackController → AgentBundleService → HdfsBundleReader
            │
            ▼
    TaskOrchestrator (drill-down, state machine)
```

**Scala LogMiningJob** currently sits **outside** this Airflow-driven path. It is a standalone, Docker-packaged Spark job with a staged pipeline pattern that reads JSON/Parquet and writes intermediate checkpoints to HDFS. It could replace or supplement the Python PySpark script in the future.

---

### Caveats / Not Found

1. **No BloomFilter or dedup** exists in the Scala module — these are exclusively in the Python module.
2. **No final output write** in LogMiningJob — the pipeline runs stages in memory and only writes intermediate checkpoints. The `miningOutput` and `evidenceBundle` paths are defined but never called.
3. **No parallel stage execution** — `PipelineConfig` has a `parallelStages` field but it is never populated or used by `PipelineOrchestrator.execute()`. Only serial `stages` are processed.
4. **No `bigdata-sec-spark` dependency on `bigdata-sec-core`** — the Spark module is fully independent with no shared code with the Java/Spring module.
5. **The Airflow DAG uses Python PySpark scripts**, not the Scala LogMiningJob. The two are parallel implementations.
6. **Test coverage is good** — 3 test files covering arg parsing, orchestrator strategies (serial, zero-row abort/warn, retry, failure abort), and stage behavior (rename, filter, defaults). However, there is no `LogIngestStageSpec` for the read path.
7. **SBT build is likely stale/minimal** — lacks assembly plugin and may not produce a runnable jar. Maven is the canonical build.
