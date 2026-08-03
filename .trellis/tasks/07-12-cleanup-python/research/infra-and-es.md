# Research: Infrastructure & Elasticsearch Architecture

- **Query**: Explore Elasticsearch and deployment infrastructure comprehensively
- **Scope**: Internal (files, configs, scripts, Docker setup)
- **Date**: 2026-07-12

## Findings

---

## 1. `bigdata-sec-es/` — Elasticsearch Index Templates & ILM

### 1.1 ILM Policy

**File**: `bigdata-sec-es/ilm/security-lifecycle.json`

Single ILM policy named `security-lifecycle` with 3 phases:

| Phase | min_age | Actions |
|---|---|---|
| **hot** | 0ms | Rollover at 50GB or 1d, priority 100 |
| **warm** | 30d | Force-merge (1 segment), shrink to 1 shard, move to `data_warm` tier, priority 50 |
| **delete** | 180d | Delete index |

All index templates reference this policy via `index.lifecycle.name: security-lifecycle`.

### 1.2 All Index Templates (17 total)

All mappings share these characteristics:
- `dynamic: "strict"` — unknown fields cause indexing rejection
- `number_of_replicas: 1`
- `refresh_interval: "30s"`
- Common base fields on every template: `@timestamp` (date), `event_type` (keyword), `risk_level` (keyword), `device_id` (keyword), `raw_log` (text, `index: false`)
- 4 high-traffic types use **5 shards**; all others use **3 shards**

| # | Template File | Index Pattern | Rollover Alias | Shards | Purpose & Domain-Specific Fields |
|---|---|---|---|---|---|
| 1 | `cloud_log.json` | `sec-cloud-*` | `sec-cloud` | **5** | Cloud infrastructure audit. Fields: `cloud_provider`, `account_id`, `region`, `resource_type`, `resource_id`, `event_name`, `source_ip`, `user_identity`, `request_params`, `response_status`, `error_code` |
| 2 | `network_log.json` | `sec-network-*` | `sec-network` | **5** | Network flow logs. Fields: `src_port`, `dst_port`, `protocol`, `action` (allow/deny), `bytes_sent`, `bytes_received` |
| 3 | `dns_log.json` | `sec-dns-*` | `sec-dns` | **5** | DNS query logs. Fields: `query`, `query_type`, `response_code`, `answers`, `protocol`, `response_time_ms` |
| 4 | `firewall_log.json` | `sec-firewall-*` | `sec-firewall` | **5** | Firewall rule hits. Fields: `src_port`, `dst_port`, `protocol`, `action`, `rule_name`, `rule_id`, `bytes_sent`, `bytes_received` |
| 5 | `host_log.json` | `sec-host-*` | `sec-host` | 3 | Host OS-level events. Fields: `process_name`, `process_id`, `file_path`, `file_hash` |
| 6 | `process_log.json` | `sec-process-*` | `sec-process` | 3 | Process execution monitoring. Fields: `process_name`, `process_id`, `parent_process`, `parent_pid`, `cmdline`, `pid`, `thread_id` |
| 7 | `file_log.json` | `sec-file-*` | `sec-file` | 3 | File system events. Fields: `file_path`, `file_name`, `file_hash`, `file_size`, `operation`, `process_name` |
| 8 | `app_log.json` | `sec-app-*` | `sec-app` | 3 | Application-level logs. Fields: `app_name`, `app_version`, `session_id`, `http_method`, `http_path`, `http_status`, `response_time_ms` |
| 9 | `auth_log.json` | `sec-auth-*` | `sec-auth` | 3 | Authentication events (flat fields, not ECS dotted). Fields: `action`, `user_name`, `auth_method`, `auth_result`, `mfa_type`, `session_id` |
| 10 | `audit_log.json` | `sec-audit-*` | `sec-audit` | 3 | User/role audit trail. Fields: `user_name`, `action`, `target_type`, `target_id`, `source_ip`, `result`, `detail` |
| 11 | `alert_log.json` | `sec-alert-*` | `sec-alert` | 3 | Security rule alerts. Fields: `rule_id`, `rule_name`, `severity`, `status`, `alert_type`, `tags`, `description` |
| 12 | `threat_log.json` | `sec-threat-*` | `sec-threat` | 3 | Threat intelligence / IoC sightings. Fields: `threat_id`, `ioc_type`, `ioc_value`, `confidence`, `severity`, `source`, `first_seen`, `last_seen`, `tags`, `description`, `reference_url` |
| 13 | `vulnerability_log.json` | `sec-vulnerability-*` | `sec-vuln` | 3 | Vulnerability scan results. Fields: `cve_id`, `cvss_score`, `severity`, `port`, `service`, `plugin_id`, `plugin_name`, `description`, `solution`, `proof` |
| 14 | `container_log.json` | `sec-container-*` | `sec-container` | 3 | Container/K8s runtime events. Fields: `cluster`, `namespace`, `pod`, `container`, `image`, `action`, `reason` |
| 15 | `kubernetes_log.json` | `sec-kubernetes-*` | `sec-kubernetes` | 3 | Kubernetes audit logs. Fields: `cluster`, `namespace`, `resource_type`, `resource_name`, `operation`, `allowed`, `source_ip`, `user_groups`, `request_uri` |
| 16 | `dlp_log.json` | `sec-dlp-*` | `sec-dlp` | 3 | Data Loss Prevention events. Fields: `rule_name`, `data_type`, `action`, `severity`, `content_snippet`, `destination`, `file_name` |
| 17 | `email_log.json` | `sec-email-*` | `sec-email` | 3 | Email security logs. Fields: `sender`, `recipient`, `subject`, `attachment_name`, `attachment_hash`, `action`, `threat`, `message_id`, `size` |
| 18 | `proxy_log.json` | `sec-proxy-*` | `sec-proxy` | 3 | Web proxy logs. Fields: `dst_url`, `http_method`, `status_code`, `user_agent`, `bytes_sent`, `bytes_received`, `content_type`, `category` |
| 19 | `registry_log.json` | `sec-registry-*` | `sec-registry` | 3 | Windows Registry events. Fields: `key_path`, `value_name`, `old_value`, `new_value`, `operation`, `process_name` |

### 1.3 Template Validation Tests

**File**: `bigdata-sec-python/tests/test_index_templates.py`

A pytest suite (296 lines) validates every mapping:
- JSON validity and top-level structure (`index_patterns` + `template`)
- ILM policy reference (`security-lifecycle`)
- Shard counts (4 high-traffic templates → 5, others → 3)
- Replica count = 1, refresh_interval present
- `dynamic: strict` on all templates
- Common fields (`@timestamp`, `event_type`, `risk_level`, `device_id`, `raw_log`) and their types
- `raw_log` has `index: false`
- Index patterns follow `sec-{type}-*` convention
- No duplicate patterns across files
- `auth_log.json` specifically: no ECS dotted fields (ensures flat underscore schema)

---

## 2. `docker/docker-compose.yml` — Core Services

**File**: `docker/docker-compose.yml` (compose v3.8)

7 services total:

| Service | Image / Build | Container Name | Port(s) | Profiles | Depends On |
|---|---|---|---|---|---|
| **postgres** | `postgres:16-alpine` | `bigdata-sec-postgres` | 5432 | _(default)_ | — |
| **elasticsearch** | `elasticsearch:8.11.0` | `bigdata-sec-es` | 9200, 9300 | _(default)_ | — |
| **api** | Build: `bigdata-sec-core/bigdata-sec-api/Dockerfile` | `bigdata-sec-api` | 8080 | _(default)_ | postgres (healthy), elasticsearch (healthy) |
| **web** | Build: `bigdata-sec-web/Dockerfile` (Nginx) | `bigdata-sec-web` | 80 | `dev` | api |
| **python** | Build: `bigdata-sec-python/Dockerfile` | `bigdata-sec-python` | — | `dev` | elasticsearch (healthy) |
| **spark** | Build: `bigdata-sec-spark/Dockerfile` | `bigdata-sec-spark` | — | `dev` | elasticsearch (healthy) |
| **prometheus** | `prom/prometheus:v2.45.0` | `bigdata-sec-prometheus` | 9090 | `monitoring` | — |
| **grafana** | `grafana/grafana:10.2.0` | `bigdata-sec-grafana` | 3000 | `monitoring` | prometheus |

**Key details**:
- ES runs in single-node mode with optional security (`xpack.security.enabled` controlled by `ES_SECURITY_ENABLED` env var, default false)
- ES uses `ES_JAVA_OPTS=-Xms512m -Xmx512m` (512MB heap)
- Volumes: `pgdata` (Postgres), `esdata` (ES data)
- Profiles: `dev` (web, python, spark), `monitoring` (prometheus, grafana); api/postgres/es are always started
- API container gets `CLAUDE_API_KEY` and `ES_HOSTS` env vars; default ES URL is `http://elasticsearch:9200`

### API Environment Variables

```
POSTGRES_URL=jdbc:postgresql://postgres:5432/bigdata_sec
POSTGRES_USER=postgres
POSTGRES_PASSWORD=postgres
ES_HOSTS=http://elasticsearch:9200
CLAUDE_API_KEY=
CLAUDE_MODEL=claude-sonnet-4-20250514
```

---

## 3. `docker/docker-compose.airflow.yml` — Airflow Services

**File**: `docker/docker-compose.airflow.yml` (compose v3.8)

3 services + 1 init job:

| Service | Image | Container | Port | Notes |
|---|---|---|---|---|
| **airflow-db** | `postgres:16-alpine` | `bigdata-sec-airflow-db` | 5433 → 5432 | Separate Postgres instance for Airflow metadata |
| **airflow-init** | `apache/airflow:2.8.0` | `bigdata-sec-airflow-init` | — | Runs `airflow db migrate` + creates admin user (`admin`/`admin`) |
| **airflow-webserver** | `apache/airflow:2.8.0` | `bigdata-sec-airflow-webserver` | 8081 → 8080 | UI, 30s start_period healthcheck |
| **airflow-scheduler** | `apache/airflow:2.8.0` | `bigdata-sec-airflow-scheduler` | — | DAG scheduler |

**Configuration**:
- Executor: `LocalExecutor`
- Load examples: false
- `AIRFLOW__WEBSERVER__EXPOSE_CONFIG: "true"`
- Volumes: mounts `bigdata-sec-python/airflow/dags` → `/opt/airflow/dags` and `bigdata-sec-python/bigdata_sec/mining/scripts` → `/opt/airflow/scripts`
- Network: `airflow-net` (bridge)
- Uses a **separate** Docker network — not connected to the main compose stack (cannot reach postgres/es/api directly)

---

## 4. `deploy/bin/init-es-templates.sh` — ES Initialization

**File**: `deploy/bin/init-es-templates.sh`

A standalone bash script that:
1. Takes optional `ES_HOST` argument (default `http://localhost:9200`)
2. PUTs the ILM policy to `/_ilm/policy/security-lifecycle` from `bigdata-sec-es/ilm/security-lifecycle.json`
3. Iterates over all `bigdata-sec-es/mappings/*.json` files, extracts the basename (e.g. `host_log` → `host`), and PUTs each as `/_index_template/{index_type}` with the full JSON content
4. Verifies by listing `/_index_template`

**Usage**: `./init-es-templates.sh [es_host]`

---

## 5. `deploy/bin/submit-spark-job.sh` — Spark Job Submission (YARN)

**File**: `deploy/bin/submit-spark-job.sh`

Submits `LogMiningJob` to YARN cluster. Requires 3 args: `taskId`, `indexType`, `basePath`.

```
Usage: ./submit-spark-job.sh <taskId> <indexType> <basePath>
Example: ./submit-spark-job.sh 1 host hdfs://namenode:8020/data/sec
```

**Spark submit parameters**:
- `--master yarn` / `--deploy-mode cluster`
- Class: `com.bigdata.sec.spark.jobs.LogMiningJob`
- `--num-executors 8`, `--executor-cores 4`, `--executor-memory 8g`
- AQE enabled: `spark.sql.adaptive.enabled=true`, `spark.sql.adaptive.skewJoin.enabled=true`, `spark.sql.adaptive.coalescePartitions.enabled=true`
- `spark.dynamicAllocation.enabled=false`
- Java 17+ module exports: `--add-exports java.base/sun.nio.ch=ALL-UNNAMED --add-opens java.base/sun.nio.ch=ALL-UNNAMED`
- Expects JAR: `bigdata-sec-spark-assembly-1.0.0.jar` (built with `sbt assembly` — note: sbt, not maven)
- App args: `--taskId`, `--indexType`, `--basePath`

---

## 6. `deploy/bin/run-spark-local.sh` — Local Spark Execution

**File**: `deploy/bin/run-spark-local.sh`

Runs `LogMiningJob` locally for development:

1. Auto-adds `--master local[1]` if no `--master` argument given
2. Builds classpath via `mvn dependency:build-classpath` (runtime scope) for `bigdata-sec-spark` into `/tmp/spark-cp.txt`
3. Adds `bigdata-sec-spark/target/classes` to classpath
4. Uses Java 17 or 21 (detected via `/usr/libexec/java_home`), explicitly avoids Java 25
5. Sets `--add-exports` and `--add-opens` for `sun.nio.ch`
6. Disables JAAS login config via `-Djdk.security.auth.login.config=/dev/null`

**Usage**: `./run-spark-local.sh --taskId <id> --indexType <type> --basePath <path>`

---

## 7. `deploy/conf/spark-defaults.conf` — Spark Configuration

**File**: `deploy/conf/spark-defaults.conf`

| Category | Setting | Value |
|---|---|---|
| Resources | `spark.executor.instances` | 8 |
| | `spark.executor.cores` | 4 |
| | `spark.executor.memory` | 8g |
| | `spark.driver.memory` | 4g |
| Dynamic Allocation | `spark.dynamicAllocation.enabled` | false |
| Shuffle | `spark.shuffle.service.enabled` | true |
| | `spark.shuffle.service.port` | 7337 |
| AQE | `spark.sql.adaptive.enabled` | true |
| | `spark.sql.adaptive.skewJoin.enabled` | true |
| | `spark.sql.adaptive.coalescePartitions.enabled` | true |
| | `spark.sql.adaptive.advisoryPartitionSizeInBytes` | 64m |
| Compression | `spark.io.compression.codec` | snappy |
| | `spark.rdd.compress` | true |
| Serialization | `spark.serializer` | KryoSerializer |
| Tuning | `spark.shuffle.file.buffer` | 64k |
| | `spark.reducer.maxSizeInFlight` | 96m |
| | `spark.sql.shuffle.partitions` | 200 |
| | `spark.memory.fraction` | 0.75 |
| | `spark.memory.storageFraction` | 0.5 |

---

## 8. `deploy/prometheus/` — Monitoring Configuration

### 8.1 Prometheus Config

**File**: `deploy/prometheus/prometheus.yml`

Two scrape jobs:

| Job Name | Metrics Path | Target | Application Label |
|---|---|---|---|
| `bigdata-sec` | `/actuator/prometheus` | `host.docker.internal:8080` | `bigdata-sec-core` |
| `spark` | `/metrics/executors/prometheus` | `host.docker.internal:4040` | `bigdata-sec-spark` |

Uses `host.docker.internal` — so Prometheus runs in Docker but scrapes the host-accessible API server (not container-to-container DNS).

### 8.2 Alert Rules

**File**: `deploy/prometheus/alert-rules.yml`

| Alert Name | Expression | Severity | Description |
|---|---|---|---|
| `TaskFailureRateHigh` | `rate(sec_task_failed_total[5m]) > 0.1` for 5m | critical | Task failure rate > 10% in last 5 minutes |
| `TaskStuckRunning` | `sec_task_running > 0` and `(time() - max by(task_id)(sec_task_duration_seconds_max)) > 7200` | warning | Task running > 2 hours without completion |

Metrics convention: `sec_*` prefix for all custom SOC metrics.

---

## 9. `deploy/grafana/` — Grafana Configuration

### 9.1 Datasource

**File**: `deploy/grafana/datasources/prometheus.yml`

- Auto-provisions Prometheus datasource at `http://prometheus:9090`
- Access mode: `proxy`
- Marked as default datasource

### 9.2 Dashboard

**File**: `deploy/grafana/dashboards/task-overview.json`

Single dashboard "SOC Task Overview" (UID: `soc-task-overview`) with 4 panels:

| Panel Title | Type | Target Metric |
|---|---|---|
| Task Creation Rate | timeseries | `sec.task.created` |
| Task Success/Fail Rate | timeseries | `sec.task.success` |
| Running Tasks | stat | `sec.task.running` |
| Task Duration P99 | timeseries | `sec.task.duration.percentile` |

Note: panel `title` and `target` fields are simplified (not full Grafana JSON model); these are likely template shorthand.

---

## 10. `bigdata-sec-python/Dockerfile` — Python Image Build

**File**: `bigdata-sec-python/Dockerfile`

```
FROM python:3.11-slim
WORKDIR /app
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
COPY requirements.txt setup.py pyproject.toml ./
RUN pip install --no-cache-dir -r requirements.txt
COPY bigdata_sec/ bigdata_sec/
RUN pip install --no-cache-dir -e .
USER appuser
HEALTHCHECK CMD python -c "import bigdata_sec; print('ok')"
CMD ["python", "-m", "pytest", "tests/", "-v"]
```

Key observations:
- **Two-stage pip install**: first `requirements.txt` (cached layers), then the package itself
- **Default CMD runs `pytest`** — not a long-running service
- Healthcheck just imports the package to verify install
- Alpine with both `addgroup`/`adduser` (BusyBox syntax, not `groupadd`/`useradd`)
- The `dev` profile service in docker-compose runs this container; it depends on ES only

---

## 11. `bigdata-sec-spark/Dockerfile` — Spark Image Build

**File**: `bigdata-sec-spark/Dockerfile`

Multi-stage build:

**Stage 1 — Builder**: `maven:3.9-eclipse-temurin-17`
- Copies `pom.xml`, Spark module `pom.xml` and sources
- Runs `mvn clean package -pl bigdata-sec-spark -am -DskipTests`

**Stage 2 — Runtime**: `bitnami/spark:3.5`
- Switches to root to create `/opt/bitnami/spark/app/`
- Copies the shaded JAR from builder
- Sets `SPARK_MASTER=local[*]` env
- Entrypoint: `spark-submit` with `--master "${SPARK_MASTER}"` running `LogMiningJob`

Key observations:
- JAR name glob: `bigdata-sec-spark-*.jar` (1.0.0-SNAPSHOT)
- `SPARK_MASTER` is overridable at container runtime via env var
- Uses Bitnami Spark 3.5 as base (not vanilla Apache Spark)
- Non-root user `1001`

---

## 12. `bigdata-sec-core/bigdata-sec-api/Dockerfile` — API Image Build

**File**: `bigdata-sec-core/bigdata-sec-api/Dockerfile` (referenced by `docker/docker-compose.yml`)

Multi-stage build:
- **Builder**: `maven:3.9-eclipse-temurin-17`, runs `dependency:go-offline` then `clean package -DskipTests`
- **Runtime**: `eclipse-temurin:17-jre-alpine`, uses Spring Boot layered JAR extraction (dependencies → spring-boot-loader → snapshot-dependencies → application)
- Runs as non-root `appuser`
- Port 8080, healthcheck on `/actuator/health`
- Entrypoint: `org.springframework.boot.loader.launch.JarLauncher`

---

## 13. `bigdata-sec-web/Dockerfile` — Web Image Build

**File**: `bigdata-sec-web/Dockerfile`

- `nginx:alpine` base
- Copies `nginx.conf` + `dist/` (presumably built static assets)
- Exposes port 80
- Standard Nginx daemon-off CMD

---

## 14. Root `pom.xml` — Module Structure

**File**: `pom.xml`

**Group**: `com.bigdata.sec`, **Version**: `1.0.0-SNAPSHOT`, **Packaging**: `pom`

**Modules**:
1. `bigdata-sec-core` (parent POM with 4 submodules)
   - `bigdata-sec-api` — Spring Boot 3.2 API (port 8080)
   - `bigdata-sec-common` — shared utilities
   - `bigdata-sec-dal` — data access layer
   - `bigdata-sec-service` — business logic
2. `bigdata-sec-spark` — Scala 2.12 + Spark 3.5

**Properties**: Java 17, Spring Boot 3.2.0, Maven compiler source/target 17 with `-parameters` flag

**Notable**: No `bigdata-sec-python` in Maven — it's a standalone Python project with its own `setup.py`/`pyproject.toml`

### bigdata-sec-spark Module (`bigdata-sec-spark/pom.xml`)

- **Parent**: `bigdata-sec` 1.0.0-SNAPSHOT
- **Scala**: 2.12.18, Scala major: 2.12
- **Spark**: 3.5.0 (provided scope)
- **Dependencies**: `spark-core`, `spark-sql` (provided), `jackson-core:2.15.2` (shaded), `scalatest:3.2.17` (test), `slf4j-simple:2.0.9` (test)
- **Build plugins**: `scala-maven-plugin:4.8.1`, `maven-surefire-plugin`, `maven-shade-plugin:3.5.1`
- **Shade plugin**: only includes `jackson-core` (minimal fat JAR)
- **Main class**: `com.bigdata.sec.spark.jobs.LogMiningJob`
- **Source dirs**: `src/main/scala`, `src/test/scala`
- **JVM args**: `-Djdk.security.allowSubjectGetter=true --add-exports=java.base/sun.nio.ch=ALL-UNNAMED`

### bigdata-sec-core Module (`bigdata-sec-core/pom.xml`)

- **Parent**: `bigdata-sec` 1.0.0-SNAPSHOT
- **Packaging**: `pom` with 4 submodules
- **Dependency management**: Spring Boot BOM 3.2.0
- **Common deps**: `spring-boot-starter-web`, `postgresql` (runtime)

---

## 15. Python Module Structure (`bigdata-sec-python/`)

### Current Source Tree (after cleanup context)

```
bigdata-sec-python/
├── Dockerfile
├── setup.py                          # setuptools with langgraph extra
├── requirements.txt                  # pytest, python-dotenv only
├── pyproject.toml
├── bigdata_sec/
│   ├── __init__.py
│   ├── agent/
│   │   ├── __init__.py
│   │   ├── run_agent.py              # CLI entry point
│   │   ├── models.py                 # Pydantic models
│   │   ├── langgraph_agent.py        # LangGraph agent (has unused InMemorySaver import)
│   │   ├── structurizer.py           # Structured data parser
│   │   └── analyzer.py               # Analysis logic
│   └── report/
│       ├── __init__.py
│       ├── report_generator.py       # Report generation
│       └── templates/
│           ├── __init__.py
│           └── markdown_template.py  # Markdown template
├── airflow/
│   └── dags/
│       └── threat_hunt_pipeline.py   # Airflow DAG
├── scripts/
│   └── generate_sample_data.py       # Sample data generator
├── tests/
│   ├── test_index_templates.py       # ES template validation
│   ├── test_langgraph_agent.py
│   ├── test_report_generator.py
│   └── test_structurizer.py
└── benchmark/
    └── benchmark_bloom_filter.py
```

**setup.py** extras:
- `langgraph`: `langgraph>=1.2.0`, `langchain-openai>=0.3.0`
- (Previously had `agent-scope` extra — removed per implement.md)

**Note**: There are `.env` files at root level for local development:
- `bigdata-sec-python/.env` contains `ES_HOSTS` and `CLAUDE_API_KEY`

---

## 16. Spark Scala Source Structure

Main source at `bigdata-sec-spark/src/main/scala/com/bigdata/sec/spark/`:

| File | Package | Purpose |
|---|---|---|
| `jobs/LogMiningJob.scala` | `spark.jobs` | Main job entry point — CLIOptions parsing, orchestrates pipeline |
| `pipeline/PipelineConfig.scala` | `spark.pipeline` | Configuration case classes |
| `pipeline/PipelineContext.scala` | `spark.pipeline` | Shared context (SparkSession, config) |
| `pipeline/PipelineOrchestrator.scala` | `spark.pipeline` | Orchestration logic — chains stages |
| `pipeline/PipelineStage.scala` | `spark.pipeline` | Stage trait/abstract class |
| `pipeline/DefaultStages.scala` | `spark.pipeline` | Concrete stage implementations |
| `pipeline/PipelineResult.scala` | `spark.pipeline` | Result types |
| `output/HdfsPathBuilder.scala` | `spark.output` | HDFS path construction |

Test files mirror under `src/test/scala/`.

---

## 17. Architecture Overview & Data Flow

### Running Modes

| Mode | How to Start | Services Included |
|---|---|---|
| **Core** (default) | `docker compose up -d` | postgres, elasticsearch, api |
| **Dev** | `docker compose --profile dev up -d` | Core + web, python, spark |
| **Monitoring** | `docker compose --profile monitoring up -d` | Core + prometheus, grafana |
| **Airflow** | `docker compose -f docker-compose.airflow.yml up -d` | airflow-db, airflow-init (ephemeral), airflow-webserver, airflow-scheduler |
| **Local dev (no Docker)** | `./deploy/bin/init-es-templates.sh` then `./deploy/bin/run-spark-local.sh` | Local ES + local Spark |

### Data Flow

1. **Log ingestion** → Elasticsearch indices matching `sec-{type}-*` patterns
2. **Spark LogMiningJob** reads from HDFS/Disk (`basePath`), processes by `indexType`, outputs to ES or HDFS
3. **Python agent** (`run_agent.py`) queries ES, runs LLM analysis via LangGraph
4. **Java API** (Spring Boot) serves REST endpoints, reads/writes Postgres & ES
5. **Airflow** orchestrates DAGs (`threat_hunt_pipeline.py`) — separate Postgres, separate network
6. **Prometheus** scrapes `/actuator/prometheus` from Spring Boot API and Spark executor metrics
7. **Grafana** visualizes SOC task metrics

### Index Naming Convention

All indices follow `sec-<type>-*` where `<type>` is one of:
`cloud`, `network`, `dns`, `firewall`, `host`, `process`, `file`, `app`, `auth`, `audit`, `alert`, `threat`, `vulnerability`, `container`, `kubernetes`, `dlp`, `email`, `proxy`, `registry`

---

## Caveats / Not Found

- No `.env` files exist at the project root (only `bigdata-sec-python/.env` contains config)
- The `submit-spark-job.sh` references an `sbt assembly` build command, but the module uses Maven with `maven-shade-plugin` — there is no `build.sbt` in the repo. The sbt reference in the error message inside the script appears stale.
- The `run-spark-local.sh` builds classpath from Maven but the submit script references `sbt` — inconsistency may indicate two different build workflows.
- No `pyproject.toml` content was inspected (file exists but empty/minimal based on Dockerfile COPY).
- The Airflow stack runs in an isolated Docker network (`airflow-net`) and cannot directly reach the core services (main compose doesn't expose an external network). They would need a shared network or host networking.
- The `bigdata-sec-python` container's default CMD runs `pytest` and exits — not suitable for long-running agent services.
