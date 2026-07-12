# Logging Guidelines

> How logging is done in this project.

---

## Overview

| Language | Library | Logger Pattern |
|----------|---------|----------------|
| Java | SLF4J + Logback | `private static final Logger log = LoggerFactory.getLogger(ClassName.class)` |
| Python | `logging` stdlib | `logger = logging.getLogger(__name__)` |
| Scala | SLF4J (provided by Spark) | `private val log = LoggerFactory.getLogger(getClass)` |

---

## Log Levels

| Level | When to use |
|-------|-------------|
| ERROR | Operation failed, manual intervention needed. Unexpected exceptions that break a workflow. |
| WARN | Operation degraded but completed. Configuration issues, retries exhausted. |
| INFO | Normal operation milestones: task start/end, request entry/exit, batch count, LLM call start/duration. |
| DEBUG | Detailed diagnostic info: dedup hits, per-file processing, cursor values. Not enabled in production. |

---

## Structured Logging

**Format (Java logback-spring.xml)**:
```
%d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] [%X{taskId:-no-task}] [%X{executionId:-}] %-5level %logger{36} - %msg%n
```

**Required MDC fields**:
- `taskId` — set in Controller entry, cleared in `finally`
- `executionId` — set in Controller entry

**Python format**:
```
%(asctime)s [%(levelname)s] [%(task_id)s] %(name)s: %(message)s
```

**Scala note**: Use string interpolation with SLF4J, NOT format-string varargs:
```scala
// CORRECT
log.info(s"Stage completed: rows=$rowCount elapsed=${elapsed}ms")

// WRONG — won't compile (primitives don't auto-box to Object)
log.info("Stage completed: rows={} elapsed={}ms", rowCount, elapsed)
```

---

## What to Log

- Request entry/exit at Controller layer (method, params, result)
- Task lifecycle transitions (create, start, complete, fail, cancel)
- External calls: LLM API (start + duration + result), ES queries (row count), Airflow
- Batch processing: record counts per stage, file sizes, compression ratios
- Error conditions with context: taskId, executionId, relevant IDs
- Circuit breaker state changes (open/closed/half-open)
- Idempotency key operations (hit/miss/exceeded)

---

## What NOT to Log

- LLM API keys, database passwords, or any secrets
- Full raw log messages from customer environments (may contain PII)
- Full HTTP request/response bodies (log only IDs and status)
- File contents exceeding 200 chars in warning messages
