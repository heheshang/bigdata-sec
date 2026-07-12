# Design: 架构图-数据流-日志增强

## Architecture

### R1: Diagrams

All diagrams are Mermaid `.mmd` files under `diagrams/`. No runtime changes — documentation only.

**R1.1 deployment-infra.mmd**
- Docker services: PostgreSQL, Elasticsearch, Prometheus, Grafana, Airflow (webserver/scheduler/worker)
- Host services: Java API (port 8080), Python Agent, Spark
- Network: port mappings, service dependencies

**R1.2 code-flow.mmd**
- Entry: `TaskController` → `TaskOrchestrator`
- Orchestration: `TaskOrchestrator` → `DeltaMiningExecutor` → `EvidenceBundleCompressor` → `PythonAgentClient`
- ES layer: `EsIndexManager`, `DeltaMiningTracker`, `DeltaMiningExecutor`
- Callback: `CallbackController` → `TaskOrchestrator`

**R1.3 data-flow-enhanced.mmd**
- 18 ES indexes with data flow direction
- Drill-down loop: report → Python agent → new evidence → merged report
- Feedback loop: analyst → `analysis_feedback` table → rule tuning
- Bloom Filter in PySpark bundle generation
- Airflow DAG trigger → Spark job → HDFS → bundle

**R1.4 architecture-overview.mmd update**
- Add drill-down component
- Add feedback loop component
- Add `analysis_feedback` table

### R2: Logging Design

**R2.1 Logback Configuration**
- File: `bigdata-sec-api/src/main/resources/logback-spring.xml`
- Rolling policy: TimeBasedRollingPolicy, daily, max 30 days
- Async appender: `LogbackAsyncAppender` with non-blocking queue
- Pattern: `%d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] %-5level %logger{36} [%X{taskId}] [%X{executionId}] - %msg%n`
- Spring Profile support: `dev` (console), `prod` (file + async)

**R2.2 Java MDC Strategy**
- `TaskController`: set MDC `taskId`/`executionId` at entry, clear in `finally`
- `CallbackController`: set MDC from callback payload
- `TaskOrchestrator`: propagate MDC to async threads via `HystrixRequestContext` or manual copy
- All 8 target classes: add `private static final Logger log = LoggerFactory.getLogger(...)`

**R2.3 Python Logging**
- `bigdata_sec/__init__.py` or `logging_config.py`: set level to `INFO`, add `task_id`/`execution_id` to log format
- Key paths: mining start/complete, ES row count, LLM call start/duration

**R2.4 Scala Logging**
- Add `logback-classic` to Spark module dependencies
- Replace `println` with `LoggerFactory.getLogger`
- Add stage execution logs in `DefaultStages.scala`

## Data Flow

### Diagram Creation Flow
```
Source files (Java/Python/Scala code, docker-compose, docs)
  → Manual analysis of architecture, dependencies, data flow
  → Mermaid `.mmd` files in diagrams/
  → Verified by GitHub Mermaid rendering
```

### Logging Flow
```
Request → Controller (set MDC) → Service (propagate MDC) → Component (use MDC)
  → Async appender → RollingFileAppender → log files (30 day retention)
```

## Trade-offs

| Decision | Choice | Alternative |
|----------|--------|-------------|
| Logback vs Log4j2 | Logback (existing SLF4J usage) | Log4j2 (would require migration) |
| Async appender | Logback AsyncAppender (non-blocking) | Synchronous (risk of I/O blocking) |
| MDC propagation | Manual try-finally | AOP (more invasive) |
| Python logging | `logging` stdlib (existing) | structlog (would add dependency) |
| Scala logging | SLF4J + logback-classic | Log4j (inconsistent with Java) |

## Rollback
- Diagrams: revert `.mmd` files
- Logback: delete `logback-spring.xml`
- Java/Python/Scala logging: revert individual file changes
- No schema or data changes — all logging is additive
