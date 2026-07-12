# Implement: 架构图-数据流-日志增强

## Implementation Checklist

### Phase 1: Diagrams (R1)

- [ ] **1.1** Create `diagrams/deployment-infra.mmd` — Docker + host service topology
- [ ] **1.2** Create `diagrams/code-flow.mmd` — Java class call chain
- [ ] **1.3** Create `diagrams/data-flow-enhanced.mmd` — full 18-index data flow
- [ ] **1.4** Update `diagrams/architecture-overview.mmd` — add drill-down/feedback

### Phase 2: Logging Infrastructure (R2.1)

- [ ] **2.1** Create `logback-spring.xml` with rolling policy + async appender
- [ ] **2.2** Add MDC setup/teardown in `TaskController` and `CallbackController`

### Phase 3: Java Class Logging (R2.2)

- [ ] **3.1** `IdempotencyInterceptor` — add SLF4J logger + key operation logs
- [ ] **3.2** `TaskController` — add request logs + MDC
- [ ] **3.3** `ReportController` — add request logs
- [ ] **3.4** `HdfsBundleReader` — add read success/failure logs
- [ ] **3.5** `EsIndexManager` — add index operation logs
- [ ] **3.6** `DeltaMiningTracker` — add cursor operation logs
- [ ] **3.7** `EvidenceFieldFilter` — add dedup/reset logs
- [ ] **3.8** `EvidenceBundleCompressor` — add compression logs

### Phase 4: Python Logging (R2.3)

- [ ] **4.1** Set Python root logger to `INFO`, add `task_id`/`execution_id` to format
- [ ] **4.2** `threat_rule_engine.py` — add rule match result logs
- [ ] **4.3** `log_normalizer.py` — add parse failure warning logs
- [ ] **4.4** `report_generator.py` — add report creation logs

### Phase 5: Scala Logging (R2.4)

- [ ] **5.1** Add logback-classic dependency to Spark `pom.xml`
- [ ] **5.2** Replace `println` with SLF4J in Spark module
- [ ] **5.3** Add stage execution logs in `DefaultStages.scala`

### Phase 6: Quality Check

- [ ] **6.1** Verify all `.mmd` files render correctly (GitHub Mermaid)
- [ ] **6.2** Verify `logback-spring.xml` loads on API startup
- [ ] **6.3** Verify Java logs contain MDC `taskId`/`executionId`
- [ ] **6.4** Verify Python logs show `[INFO]` with `task_id`
- [ ] **6.5** Verify Scala logs use SLF4J (no `println`)
- [ ] **6.6** Run `mvn compile` — no compilation errors
- [ ] **6.7** Run Python tests — no regressions

## Validation Commands

```bash
# Java compilation
mvn compile -pl bigdata-sec-core/bigdata-sec-api -am

# Python tests
cd bigdata-sec-python && python -m pytest tests/ -x -q

# Verify logback config
ls bigdata-sec-core/bigdata-sec-api/src/main/resources/logback-spring.xml

# Verify diagrams
ls diagrams/*.mmd

# Check no println in Scala
grep -r "println" bigdata-sec-spark/src/main/scala/
```

## Risky Files
- `bigdata-sec-core/bigdata-sec-api/src/main/resources/application.yml` — accidental config change
- `bigdata-sec-spark/pom.xml` — dependency version conflict
- `bigdata-sec-python/bigdata_sec/rules/threat_rule_engine.py` — logic change risk

## Rollback Points
- After Phase 1 (diagrams): safe, no code changes
- After Phase 2 (logback + MDC): safe, additive only
- After Phase 3 (Java logging): safe, additive only
- After Phase 4 (Python logging): safe, additive only
- After Phase 5 (Scala logging): safe, additive only
