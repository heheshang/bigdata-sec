# SOC 安全运营平台 — 全链路测试流程

> 基于 bigdata-sec 项目架构的五层体系（AI 研判 → 后端调度 → 大数据计算 → 检索存储 → 持久化数据），覆盖 Java/Spring Boot、Scala/Spark、Python 三种技术栈，构建从单元测试到生产验收的完整测试体系。

---

## 1. 测试全景图

```
┌─────────────────────────────────────────────────────────────────────┐
│                      生产验收 / 混沌工程                              │
│              (告警规则验证 · 故障注入 · 容量压测)                       │
├─────────────────────────────────────────────────────────────────────┤
│                  端到端集成测试 (SpringBootTest)                       │
│         (API → 任务状态机 → ES → Spark → LLM → 报告的完整链路)          │
├─────────────────────────────────────────────────────────────────────┤
│        模块集成测试 (Testcontainers · Docker-Compose)                  │
│      (ES 索引管理 · Delta 增量挖掘 · 证据压缩 · 跨模块协作)              │
├─────────────────────────────────────────────────────────────────────┤
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────────────────┐  │
│  │  Java 单元测试  │  │ Scala 单元测试 │  │   Python 单元测试          │  │
│  │ (JUnit5+Mockito)│  │ (ScalaTest)  │  │ (pytest)                  │  │
│  │              │  │              │  │                          │  │
│  │- 状态机流转    │  │- Pipeline    │  │- 日志规范化                │  │
│  │- ES 索引管理   │  │  Stage 组合   │  │- 威胁规则引擎              │  │
│  │- 证据压缩算法   │  │- Orchestrator│  │- LLM Agent 解析           │  │
│  │- Delta 挖掘    │  │  Retry/Abort │  │- 报告生成                 │  │
│  │- 幂等性拦截器   │  │- SparkJob    │  │- 数据结构化 & 截断审计      │  │
│  └──────────────┘  └──────────────┘  └──────────────────────────┘  │
├─────────────────────────────────────────────────────────────────────┤
│                   静态检查 & 代码质量                                  │
│      (Maven Checkstyle · ScalaFmt · Ruff/Pylint · SpotBugs)         │
└─────────────────────────────────────────────────────────────────────┘
```

---

## 2. 项目测试现状

| 测试层 | 框架 | 已有测试文件 | 覆盖率目标 |
|--------|------|-------------|-----------|
| Java 单元测试 | JUnit 5 + Mockito | 4 文件 | 核心逻辑 ≥ 90% |
| Scala 单元测试 | ScalaTest | 4 文件 | 核心逻辑 ≥ 90% |
| Python 单元测试 | pytest | 5 文件 | 核心逻辑 ≥ 90% |
| 集成测试 | Testcontainers | 暂无 | 关键链路 100% |
| E2E 测试 | SpringBootTest + Docker | 暂无 | 主流程 100% |

### 2.1 已覆盖的测试点

| 模块 | 测试文件 | 测试内容 |
|------|---------|---------|
| Java: 任务状态机 | TaskStateMachineTest.java | 8 条合法转换 + 4 条非法转换 + PENDING_MANUAL_REVIEW 转换 |
| Java: ES 索引管理 | EsIndexManagerTest.java | 索引创建 (不存在/已存在)、ILM 策略应用、Rollover |
| Java: 证据压缩 | EvidenceBundleCompressorTest.java | 字段过滤、去重、JSON Lines 压缩、压缩比估算 |
| Java: Delta 挖掘 | DeltaMiningExecutorTest.java | Circuit Breaker 配置 (基础冒烟) |
| Scala: Pipeline Stage | PipelineStageSpec.scala | FieldNormalizeStage (列重命名、缺失列)、RuleMatchStage (空过滤、全空)、Stage 默认属性 |
| Scala: Pipeline Orchestrator | PipelineOrchestratorSpec.scala | 串行执行、空行中止、空行警告继续、失败重试、失败中止 |
| Scala: LogMiningJob | LogMiningJobSpec.scala | CLI 参数解析 (完整/空/部分覆盖) |
| Scala: 基础 | ExampleSpec.scala | 占位测试 (1+1==2) |
| Python: 日志规范化 | test_log_normalizer.py | JSON/Syslog/Nginx 解析、自动检测、错误处理、未知格式 |
| Python: 威胁规则引擎 | test_threat_rule_engine.py | IP 匹配、SQL 注入、XSS、路径遍历、C2、SSH 暴力破解、干净日志、严重级排序 |
| Python: 数据结构化 | test_structurizer.py | 基础结构化、去重、截断高威胁保留、截断统计、空事件、混合风险 |
| Python: LLM Agent | test_llm_agent.py | 分析结果检查器 (回退/关键/普通)、跨索引关联、LLM 响应解析、Prompt 构建 |
| Python: 报告生成 | test_report_generator.py | 基础报告、回退报告、空分析、Markdown 输出、JSON 输出 |

### 2.2 测试缺口分析

```
状态: ✅ 已覆盖   ⚠️ 部分覆盖   ❌ 未覆盖

模块                   单元测试    集成测试    E2E 测试
─────────────────────────────────────────────────────
Java: API Controller     ❌         ❌         ❌
Java: 幂等性拦截器        ❌         ❌         ❌
Java: TaskOrchestrator   ❌         ❌         ❌
Java: TaskTimeoutWatcher ❌         ❌         ❌
Java: SparkJobKiller     ❌         ❌         ❌
Java: TaskConfigService  ❌         ❌         ❌
Java: AsyncConfig        ❌         ❌         ❌
Java: Metrics/Task       ❌         ❌         ❌
Java: Flyway Migration   ❌         ❌         ❌
Scala: HdfsPathBuilder   ❌         ❌         ❌
Scala: PipelineConfig    ❌         ❌         ❌
Python: LLM Agent 重试   ❌         ❌         ❌
Python: CrossIndexCorrelator ✅       ❌         ❌
ES: ILM 策略验证          ❌         ❌         ❌
完整 E2E (API→报告)      ❌         ❌         ❌
```

---

## 3. 测试分层策略

### 3.1 单元测试 (Unit Tests)

**目标**: 验证单个类/模块的正确性，所有外部依赖通过 Mock/Stub 隔离。

#### Java — JUnit 5 + Mockito

| 模块 | 必测场景 | Mock 策略 |
|------|---------|-----------|
| TaskStateMachine | 所有 10 种合法转换、6 种非法转换、边界条件 | 纯逻辑，无需 Mock |
| TaskOrchestrator | 异步执行完成、异常回滚、Spark 提交失败 | Mock TaskStateMachine / JdbcTemplate |
| TaskTimeoutWatcher | RUNNING 超时 2h → FAILED、AI_PENDING 超时 30min → FAILED、未超时不操作 | Mock JdbcTemplate |
| SparkJobKiller | YARN Kill 成功、YARN Kill 超时、Local 模式跳过 | Mock RestTemplate |
| IdempotencyInterceptor | 携带 Key 且存在、携带 Key 且不存在、无 Key、过期 Key 清理 | Mock HttpServletRequest |
| TaskController | 创建任务、启动、取消、查询、分页、幂等 Key Header | Mock TaskOrchestrator / JdbcTemplate |
| ReportController | 查询报告列表、按 ID 查询、按任务 ID 查询、空结果 | Mock JdbcTemplate |
| EsIndexManager | 创建模板、删除模板、ILM 策略创建、Rollover、全部已存在 | Mock ElasticsearchClient / RestClient |
| DeltaMiningExecutor | Circuit Breaker 半开/关闭/打开、PIT 打开/关闭、滚动查询、无新数据 | Mock ElasticsearchClient |
| DeltaMiningTracker | 获取游标(有记录/无记录/空表)、记录游标 | Mock DataSource / JdbcTemplate |
| EvidenceBundleCompressor | 字段过滤、按风险级别去重、压缩比统计、空输入 | 无外部依赖 |
| TaskMetrics | 计数器自增、Timer 记录、Gauge 值报告 | Mock MeterRegistry |

**测试配置** (测试基类)：

```java
@ExtendWith(MockitoExtension.class)
class BaseUnitTest { }
```

**Gradle/Maven 配置** — 跳过集成测试：

```bash
mvn test -DskipITs=true
```

#### Scala — ScalaTest FlatSpec

| 模块 | 必测场景 |
|------|---------|
| PipelineStage (每个实现) | LogIngestStage 空输入、FieldNormalizeStage 列映射/缺失、RuleMatchStage 全匹配/无匹配 |
| PipelineOrchestrator | 串行 3 阶段、零行中止/警告/跳过、失败重试 N 次、失败跳过、混合策略、Checkpoint 恢复 |
| PipelineConfig | DSL 构建、策略组合 |
| HdfsPathBuilder | 日期格式、任务 ID 拼接、多索引类型、Edge Cases（年末跨年） |
| LogMiningJob | CLI 参数全量/缺省/部分覆盖、SparkSession 创建与释放 (finally) |

**SparkSession 生命周期管理**：

```scala
trait SparkSpec extends AnyFlatSpec with Matchers with BeforeAndAfterAll {
  protected var spark: SparkSession = _

  override def beforeAll(): Unit = {
    spark = SparkSession.builder()
      .master("local[1]")
      .appName(getClass.getSimpleName)
      .config("spark.ui.enabled", "false")
      .config("spark.sql.shuffle.partitions", "4")
      .getOrCreate()
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
  }
}
```

#### Python — pytest

| 模块 | 必测场景 |
|------|---------|
| LogNormalizer | 4 种格式 (JSON/Syslog/Nginx/Unknown)、字段映射、错误日志、边界空输入 |
| ThreatRuleEngine | 6 种规则触发 + 干净日志 + 多规则匹配 + 严重度排序 + SSH 暴力破解状态重置 |
| Structurizer | 基础结构化、去重、截断优先保留 CRITICAL、截断统计、空事件、500+ 事件截断边界 |
| LLMAgent | 响应解析(完整/不完整/空)、重试逻辑(0/1/3 次成功)、全部失败回退、Prompt 构建、CrossIndexCorrelator (IP/用户/时间线) |
| ReportGenerator | 完整报告、回退报告、空分析、Markdown 渲染、JSON 序列化 |

**运行命令**：

```bash
cd bigdata-sec-python && python -m pytest tests/ -v --tb=short
```

### 3.2 集成测试 (Integration Tests)

**目标**: 验证跨模块/跨服务交互的正确性，通过 Testcontainers 启动真实中间件。

#### 3.2.1 ES 索引管理集成测试

```java
@ExtendWith(SpringExtension.class)
@Testcontainers
class EsIndexManagerIT {
    @Container
    static ElasticsearchContainer es = new ElasticsearchContainer("elasticsearch:8.11.0");

    private EsIndexManager indexManager;

    @BeforeEach
    void setup() {
        var client = EsClientFactory.createClient(es.getHttpHostAddress());
        indexManager = new EsIndexManager(client);
    }

    @Test
    void shouldCreateIndexTemplate() {
        indexManager.createTemplate("host_log",
            new String(Objects.requireNonNull(
                getClass().getClassLoader().getResourceAsStream("mappings/host_log.json")
                    .readAllBytes())));
        assertTrue(indexManager.templateExists("host_log"));
    }

    @Test
    void shouldApplyILMPolicy() {
        indexManager.applyILMPolicy("security-lifecycle");
        var policy = es.getClient().indexLifecycle()
            .getLifecyclePolicy("security-lifecycle");
        assertNotNull(policy);
    }
}
```

#### 3.2.2 Delta 增量挖掘集成测试

| 场景 | 步骤 | 验证 |
|------|------|------|
| 首次全量扫描 | ES 写入 100 条，首次 Delta 挖掘 | 返回全部 100 条，游标记录最新时间 |
| 增量扫描 | 再写入 50 条，再次 Delta 挖掘 | 仅返回新增 50 条 |
| 空增量 | 无新写入，Delta 挖掘 | 返回 0 条 |
| Circuit Breaker OPEN | ES 集群不可用 | 抛出异常，熔断器自动打开 |
| Circuit Breaker HALF_OPEN | 恢复后查询 | 熔断器半开 → 关闭 |

#### 3.2.3 证据压缩集成测试

```java
@Test
void shouldCompressAndVerifyEvidenceBundle() {
    var records = List.of(
        Map.of("@timestamp", "2024-01-15T10:00:00Z", "src_ip", "10.0.0.1",
               "event_type", "LOGIN", "risk_level", "HIGH",
               "raw_log", "some long log content..."),
        // ... 更多记录
    );
    var outputPath = compressor.compressToParquet(records, "/tmp/test-evidence");
    assertTrue(Files.exists(outputPath));
    assertTrue(Files.size(outputPath) < estimateRawSize(records)); // 验证压缩
}
```

#### 3.2.4 PostgreSQL + Flyway 集成测试

```java
@SpringBootTest
@Testcontainers
class DatabaseMigrationIT {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private DataSource dataSource;

    @Test
    void shouldApplyAllMigrations() {
        var jdbc = new JdbcTemplate(dataSource);
        var tables = jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'");
        assertThat(tables).extracting("table_name")
            .contains("task_config", "task_execution", "analysis_report",
                      "audit_log", "task_idempotency");
    }
}
```

### 3.3 端到端测试 (E2E Tests)

**目标**: 验证完整链路从 API → 状态机 → ES → Spark → LLM → 报告的正确性。

#### 3.3.1 主流程 E2E (SpringBootTest + Testcontainers)

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class FullPipelineE2ETest {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container
    static ElasticsearchContainer es = new ElasticsearchContainer("elasticsearch:8.11.0");

    @Autowired
    private TestRestTemplate restTemplate;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void testFullPipeline() {
        // 1. 创建任务
        var createReq = Map.of("task_name", "E2E-Test",
                               "task_type", "ES_DELTA",
                               "params", Map.of("index", "sec-host-*", "time_range", "24h"));
        var createResp = restTemplate.postForEntity("/api/v1/tasks", createReq, Long.class);
        assertThat(createResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        Long taskId = createResp.getBody();

        // 2. 幂等性验证
        var idempResp = restTemplate.exchange(
            RequestEntity.post(URI.create("/api/v1/tasks"))
                .header("Idempotency-Key", "e2e-test-key")
                .body(createReq),
            Long.class);
        assertThat(idempResp.getBody()).isEqualTo(taskId);

        // 3. 启动任务
        restTemplate.postForEntity("/api/v1/tasks/{id}/start", null, Void.class, taskId);

        // 4. 轮询等待完成 (带超时)
        await().atMost(30, TimeUnit.SECONDS).until(() -> {
            var state = jdbc.queryForObject(
                "SELECT status FROM task_execution WHERE task_config_id = ?",
                String.class, taskId);
            return "SUCCESS".equals(state) || "FAILED".equals(state);
        });

        // 5. 验证状态
        var finalState = jdbc.queryForObject(
            "SELECT status FROM task_execution WHERE task_config_id = ?",
            String.class, taskId);
        assertThat(finalState).isEqualTo("SUCCESS");

        // 6. 验证报告
        var reports = jdbc.queryForList(
            "SELECT * FROM analysis_report WHERE task_execution_id = " +
            "(SELECT id FROM task_execution WHERE task_config_id = ?)", taskId);
        assertThat(reports).isNotEmpty();
    }
}
```

#### 3.3.2 异常路径 E2E

| 场景 | 测试方法 |
|------|---------|
| 任务创建失败 (参数不合法) | 断言 400 响应 |
| 取消运行中任务 | 启动后立即取消 → CANCELLED |
| 取消已完成任务 | 断言失败 (不可取消) |
| CRITICAL 威胁 → 人工审核 | Mock LLM 返回 CRITICAL → PENDING_MANUAL_REVIEW |
| LLM 不可用 → 人工审核 | Mock LLM 返回 fallback → PENDING_MANUAL_REVIEW |
| 人工审核通过 → SUCCESS | POST /api/v1/tasks/{id}/review → SUCCESS & 报告生成 |
| 人工审核驳回 → FAILED | POST /api/v1/tasks/{id}/reject → FAILED |
| RUNNING 超时 2h | Mock 时间 → FAILED |
| AI_PENDING 超时 30min | Mock 时间 → FAILED |
| 幂等 Key 24h 过期 | 插入过期记录 → 正常创建新任务 |

#### 3.3.3 Spark Local Mode E2E

验证 Spark Pipeline 在 `local[*]` 模式下完整执行：

```scala
class SparkPipelineE2ETest extends SparkSpec {
  behavior of "Spark Pipeline E2E"

  it should "execute full pipeline with real data" in {
    val testData = spark.createDataFrame(Seq(
      Row("2024-01-15T10:00:00Z", "srv01", "LOGIN", "10.0.0.1", ""),
      Row("2024-01-15T10:01:00Z", "srv01", "BRUTE_FORCE", "10.0.0.1", "")
    ), testSchema)

    val config = PipelineConfig(
      stages = List(
        new LogIngestStage,
        new FieldNormalizeStage,
        new RuleMatchStage
      ),
      onZeroRows = AbortOnZeroRows,
      onFailure = AbortOnFailure
    )

    val ctx = PipelineContext(spark, 1L, "host", "/tmp/e2e-test", Map.empty)
    val results = new PipelineOrchestrator().execute(ctx, config)

    results.last.error shouldBe None
    results.last.rowCount should be > 0L
  }
}
```

#### 3.3.4 Python 服务链路 E2E

验证 Python 预处理 → 规则匹配 → AI 研判 → 报告生成的完整链路：

```python
class TestPythonPipelineE2E:
    def test_full_pipeline(self):
        # 1. 日志规范化 (JSON → 标准化事件)
        raw_logs = [
            '{"timestamp": "2024-01-15T10:00:00Z", "host": "srv01", '
            '"message": "Failed password for root from 10.0.0.1", "level": "ERROR"}',
            '{"timestamp": "2024-01-15T10:01:00Z", "host": "srv01", '
            '"message": "Failed password for root from 10.0.0.1", "level": "ERROR"}',
        ]
        normalized = [normalize_log(log, "json") for log in raw_logs]

        # 2. 规则匹配
        threats = []
        for log in normalized:
            threats.extend(evaluate(log))
        assert len(threats) > 0  # SSH 暴力破解应被检测

        # 3. 结构化 (含截断审计)
        structurizer = Structurizer()
        structured = structurizer.structurize(normalized)
        assert structured.truncation_stats is not None

        # 4. AI 研判 (Mock API)
        agent = LLMAgent(api_key="mock")
        analysis = agent.analyze_threats(structured)

        # 5. 报告生成
        generator = ReportGenerator()
        report = generator.generate(analysis, {"task_id": 1, "task_name": "E2E"})
        assert "summary" in report
        assert "recommendations" in report
```

### 3.4 生产验收测试 (Production Acceptance)

#### 3.4.1 告警规则验证

验证 Prometheus 告警规则的预期行为：

```yaml
# alert-rules-test.yml — 精简版测试告警
# 执行: promtool test rules alert-rules-test.yml
rule_files:
  - deploy/prometheus/alert-rules.yml

evaluation_interval: 1m

tests:
  - interval: 1m
    input_series:
      - series: 'sec_task_failed_total{application="bigdata-sec"}'
        values: '0+1x10'  # 10 分钟内持续失败
    alert_rule_test:
      - alertname: TaskFailureRateHigh
        eval_time: 10m
        exp_alerts:
          - exp_labels: { severity: critical }
            exp_annotations: { summary: "Task failure rate > 10% in last 5 minutes" }
```

#### 3.4.2 压力测试

| 场景 | 目标 | 指标 |
|------|------|------|
| API 创建任务 | 100 TPS | P99 < 500ms, 0% error |
| ES Delta 挖掘 | 10 万条/次 | P99 < 30s |
| Spark 批处理 | 1000 万条 | 完成 < 10min |
| LLM 并发分析 | 5 QPS | P99 < 30s |
| 报告查询 | 50 TPS | P99 < 200ms |

#### 3.4.3 故障注入 (Chaos Engineering)

| 故障场景 | 注入方式 | 预期行为 |
|---------|---------|---------|
| ES 集群不可用 | 停止 ES 容器 | Circuit Breaker OPEN → 任务 FAILED + 告警 |
| LLM API 超时 | Mock 超时响应 | Retry 3 次 → PENDING_MANUAL_REVIEW |
| PostgreSQL 连接池耗尽 | 注入慢查询 | 连接池等待 → 限流拒绝 |
| YARN ResourceManager 不可用 | 屏蔽端口 | Spark 提交失败 → 任务 FAILED |
| 磁盘空间不足 | 填充 HDFS | Spark 写入失败 → 任务 FAILED + 告警 |

---

## 4. 测试数据管理

### 4.1 测试数据工厂

```java
public class TestDataFactory {
    public static Map<String, Object> createHostLog(
            String timestamp, String host, String eventType,
            String riskLevel, String srcIp) {
        return Map.of(
            "@timestamp", timestamp,
            "device_id", host,
            "hostname", host,
            "event_type", eventType,
            "risk_level", riskLevel,
            "src_ip", srcIp,
            "message", "sample log message"
        );
    }

    public static TaskConfig createTaskConfig(String name, String type) {
        TaskConfig config = new TaskConfig();
        config.setTaskName(name);
        config.setTaskType(type);
        config.setParams("{\"index\": \"sec-host-*\"}");
        config.setCreatedBy("test-user");
        return config;
    }
}
```

### 4.2 ES 测试数据种子

```java
@Test
void seedTestData(ElasticsearchClient client, String index) throws IOException {
    for (int i = 0; i < 1000; i++) {
        var doc = TestDataFactory.createHostLog(
            Instant.now().minus(i, ChronoUnit.MINUTES).toString(),
            "srv" + (i % 10),
            i % 3 == 0 ? "LOGIN" : i % 3 == 1 ? "BRUTE_FORCE" : "PORT_SCAN",
            i % 5 == 0 ? "CRITICAL" : i % 5 == 1 ? "HIGH" : "MEDIUM",
            "10.0.0." + (i % 255)
        );
        client.index(i -> i.index(index).document(doc));
    }
    client.indices().refresh(r -> r.index(index));
}
```

---

## 5. 测试自动化 & CI/CD

### 5.1 CI Pipeline (GitHub Actions 示例)

```yaml
name: Test & Quality
on: [push, pull_request]

jobs:
  java-test:
    runs-on: ubuntu-latest
    services:
      postgres:
        image: postgres:16-alpine
        env: { POSTGRES_DB: bigdata_sec, POSTGRES_USER: postgres, POSTGRES_PASSWORD: postgres }
        ports: [5432:5432]
      elasticsearch:
        image: elasticsearch:8.11.0
        env: { discovery.type: single-node, xpack.security.enabled: false }
        ports: [9200:9200]
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { java-version: '17', distribution: 'temurin' }
      - run: mvn verify -pl bigdata-sec-core
      - run: mvn test -pl bigdata-sec-spark

  python-test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-python@v5
        with: { python-version: '3.11' }
      - run: pip install -r bigdata-sec-python/requirements.txt
      - run: python -m pytest bigdata-sec-python/tests/ -v --cov=bigdata_sec

  e2e-test:
    needs: [java-test, python-test]
    runs-on: ubuntu-latest
    services:
      postgres: ...
      elasticsearch: ...
    steps:
      - run: mvn verify -pl bigdata-sec-core -Pintegration-test

  quality:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - run: mvn checkstyle:check spotbugs:check
      - run: pip install ruff && ruff check bigdata-sec-python/
      - run: mvn verify -Psonarqube  # 代码覆盖率上报
```

### 5.2 测试阶段执行计划

| 阶段 | 命令 | 执行时机 | 预期耗时 |
|------|------|---------|---------|
| 静态检查 | `mvn checkstyle:check` + `ruff check` | pre-commit / CI | < 1min |
| Java 单元测试 | `mvn test -pl bigdata-sec-core` | pre-commit / CI | < 3min |
| Scala 单元测试 | `mvn test -pl bigdata-sec-spark` | pre-commit / CI | < 5min |
| Python 单元测试 | `python -m pytest tests/ -v` | pre-commit / CI | < 1min |
| 集成测试 | `mvn verify -Pintegration-test` | CI (合并前) | < 10min |
| E2E 测试 | `mvn verify -Pfull-e2e` | CI (合并前) | < 15min |
| 压力测试 | `./deploy/bin/load-test.sh` | 预发布 | < 30min |
| 验收测试 | `./deploy/bin/acceptance.sh` | 发布前 | < 20min |

### 5.3 质量门禁 (Quality Gates)

| 门禁 | 阈值 | 违规处理 |
|------|------|---------|
| 单元测试通过率 | 100% | 阻断合并 |
| 核心模块代码覆盖率 | ≥ 90% | 阻断合并 |
| 总代码覆盖率 | ≥ 80% | 阻断合并 |
| Checkstyle 违规 | 0 blocker/critical | 阻断合并 |
| SpotBugs 违规 | 0 | 阻断合并 |
| Python Ruff 违规 | 0 error | 阻断合并 |
| 集成测试通过率 | 100% | 阻断合并 |
| E2E 测试通过率 | 100% | 阻断合并 |

---

## 6. 各层测试矩阵

### 6.1 AI 研判应用层 (Python)

| 测试场景 | UT | IT | E2E | 优先级 |
|---------|:--:|:--:|:---:|:------:|
| 日志规范化 (4 格式) | ✅ | — | — | P0 |
| 威胁规则匹配 (6 规则) | ✅ | — | ✅ | P0 |
| 多规则组合匹配 | ✅ | — | — | P1 |
| SSH 暴力破解状态累积 | ✅ | — | — | P0 |
| 数据结构化 & 去重 | ✅ | — | — | P0 |
| 截断审计 & 高风险丢失告警 | ✅ | — | ✅ | P0 |
| LLM Prompt 构建 | ✅ | — | — | P0 |
| LLM 响应解析 (完整/部分/空) | ✅ | — | — | P0 |
| LLM 重试 & 退避 | ❌ | — | ✅ | P0 |
| LLM 全失败 → 人工审核 | ❌ | — | ✅ | P0 |
| 跨索引关联 (IP/用户/时间线) | ✅ | — | ✅ | P1 |
| CRITICAL 威胁 → 审核门禁 | ✅ | — | ✅ | P0 |
| 报告生成 (正常/回退/空) | ✅ | — | ✅ | P0 |
| 全文 Pipeline 端到端 | — | — | ✅ | P0 |

### 6.2 后端服务调度层 (Java)

| 测试场景 | UT | IT | E2E | 优先级 |
|---------|:--:|:--:|:---:|:------:|
| 任务状态机 10+6 条转换 | ✅ | — | ✅ | P0 |
| PENDING_MANUAL_REVIEW 转换 | ✅ | — | ✅ | P0 |
| 幂等 Key (存在/不存在/过期) | ❌ | — | ✅ | P0 |
| REST API CRUD | ❌ | — | ✅ | P0 |
| 异步任务编排 (成功/异常) | ❌ | — | ✅ | P0 |
| RUNNING 超时 2h → FAILED | ❌ | — | ✅ | P1 |
| AI_PENDING 超时 30min → FAILED | ❌ | — | ✅ | P1 |
| Cancel → Spark/YARN Kill | ❌ | — | ✅ | P1 |
| @Async 线程池配置 | — | ❌ | — | P2 |
| Micrometer 指标上报 | — | ❌ | — | P2 |
| Prometheus 告警规则 | — | — | ❌ | P2 |

### 6.3 大数据计算层 (Scala/Spark)

| 测试场景 | UT | IT | E2E | 优先级 |
|---------|:--:|:--:|:---:|:------:|
| Pipeline Stage 可组合性 | ✅ | — | — | P0 |
| FieldNormalizeStage 列映射 | ✅ | — | — | P0 |
| RuleMatchStage 匹配/过滤 | ✅ | — | — | P0 |
| Orchestrator 串行执行 | ✅ | — | ✅ | P0 |
| Orchestrator 零行 (中止/警告/跳过) | ✅ | — | ✅ | P0 |
| Orchestrator 失败重试 N 次 | ✅ | — | ✅ | P0 |
| Orchestrator 失败中止/跳过 | ✅ | — | ✅ | P0 |
| Checkpoint 恢复 (失败后继续) | ❌ | — | ❌ | P1 |
| 并行 Stage 执行 | ❌ | — | ❌ | P2 |
| LogMiningJob CLI 参数 | ✅ | — | — | P0 |
| SparkSession finally 释放 | ✅ | — | ✅ | P0 |
| HDFS 路径生成 (日/任务/索引) | ❌ | — | — | P1 |
| 数据倾斜 AQE 打散 | — | — | ❌ | P2 |

### 6.4 检索存储层 (ES + HDFS)

| 测试场景 | UT | IT | E2E | 优先级 |
|---------|:--:|:--:|:---:|:------:|
| ES 索引模板创建/跳过 | ✅ | ✅ | — | P0 |
| ES ILM 策略应用 | — | ✅ | — | P0 |
| ES Rollover 操作 | — | ✅ | — | P1 |
| Delta 增量挖掘 — 首次全量 | ✅ | ✅ | ✅ | P0 |
| Delta 增量挖掘 — 增量 | — | ✅ | ✅ | P0 |
| Delta 增量挖掘 — 空增量 | — | ✅ | ✅ | P0 |
| PIT + search_after 全遍历 | — | ✅ | ✅ | P0 |
| Circuit Breaker 打开/半开/关闭 | ✅ | ✅ | ✅ | P0 |
| 证据压缩 — 字段过滤 | ✅ | — | — | P0 |
| 证据压缩 — 去重 & 压缩比 | ✅ | ✅ | — | P0 |
| HDFS Parquet 写入/读取 | — | — | ❌ | P2 |

### 6.5 持久化数据层 (PostgreSQL)

| 测试场景 | UT | IT | E2E | 优先级 |
|---------|:--:|:--:|:---:|:------:|
| Flyway 全部迁移应用 | — | ✅ | — | P0 |
| 5 张表结构正确性 | — | ✅ | — | P0 |
| task_idempotency TTL 清理 | — | ✅ | — | P0 |
| task_execution 索引 | — | ✅ | — | P1 |

---

## 7. Mock 策略规范

### 7.1 外部服务 Mock 配置

| 外部服务 | Mock 框架 | 线程数 | 延迟模拟 |
|---------|----------|--------|---------|
| Elasticsearch | Mockito (Java) | N/A | 无需模拟 |
| Claude API | unittest.mock (Python) | N/A | `side_effect` 控制 |
| YARN ResourceManager | MockRestServiceServer | N/A | 无需模拟 |
| HDFS | 临时本地目录 | N/A | 无需模拟 |

### 7.2 LLM API Mock 示例

```python
@pytest.fixture
def mock_llm_success():
    with patch('anthropic.Anthropic') as mock:
        client = mock.return_value
        msg = MagicMock()
        msg.content = [MagicMock(text="""1. THREAT_SUMMARY
Multiple brute force attempts detected.
2. ATTACK_CHAIN
Brute force from 10.0.0.1 to srv01.
3. RISK_ASSESSMENT
HIGH: Brute force in progress.
4. AFFECTED_ASSETS
srv01
5. RECOMMENDATIONS
Block IP 10.0.0.1.""")]
        client.messages.create.return_value = msg
        yield mock

def test_llm_analysis_with_mock(mock_llm_success):
    agent = LLMAgent(api_key="test")
    result = agent.analyze_threats(sample_structured_input)
    assert "THREAT_SUMMARY" in result
    assert "Block IP" in result.get("RECOMMENDATIONS", "")
```

### 7.3 时间依赖 Mock

```java
@Test
void testTimeoutScenario() {
    var watcher = new TaskTimeoutWatcher(jdbcTemplate, clock);
    // Mock 时间前进 2h
    when(clock.instant()).thenReturn(
        Instant.now().plus(2, ChronoUnit.HOURS));

    watcher.checkTimeouts();
    verify(jdbcTemplate).update(
        contains("UPDATE task_execution SET status = 'FAILED'"),
        any());
}
```

---

## 8. 测试运行脚本

### 8.1 一键运行全部测试

```bash
#!/bin/bash
# run-all-tests.sh — SOC Platform Full Test Suite
set -euo pipefail

echo "=== 1. Static Analysis ==="
mvn checkstyle:check -pl bigdata-sec-core
ruff check bigdata-sec-python/bigdata_sec/

echo "=== 2. Java Unit Tests ==="
mvn test -pl bigdata-sec-core -Dtest="*Test"

echo "=== 3. Scala Unit Tests ==="
mvn test -pl bigdata-sec-spark

echo "=== 4. Python Unit Tests ==="
cd bigdata-sec-python
python -m pytest tests/ -v --tb=short
cd ..

echo "=== 5. Start Docker Services ==="
docker compose -f docker/docker-compose.yml up -d
trap 'docker compose -f docker/docker-compose.yml down' EXIT

echo "=== 6. Integration Tests ==="
# 等待服务就绪
./deploy/bin/wait-for-services.sh
mvn verify -pl bigdata-sec-core -Pintegration-test

echo "=== 7. E2E Tests ==="
mvn verify -pl bigdata-sec-core -Pe2e-test

echo "=== All tests passed ==="
```

### 8.2 测试覆盖率报告

```bash
# Java (JaCoCo)
mvn verify -Pcoverage
open bigdata-sec-core/target/site/jacoco/index.html

# Python (pytest-cov)
python -m pytest tests/ --cov=bigdata_sec --cov-report=html
open htmlcov/index.html

# Scala (scoverage)
mvn test -pl bigdata-sec-spark -Pcoverage
open bigdata-sec-spark/target/scoverage-report/index.html
```

---

## 9. 附录

### A. 测试文件命名规范

| 测试类型 | Java | Scala | Python |
|---------|------|-------|--------|
| 单元测试 | `*Test.java` | `*Spec.scala` | `test_*.py` |
| 集成测试 | `*IT.java` | `*ITSpec.scala` | `test_*_it.py` |
| E2E 测试 | `*E2ETest.java` | `*E2ESpec.scala` | `test_*_e2e.py` |

### B. 测试标记/标签规范

```python
# pytest markers
@pytest.mark.slow       # 慢测试（可跳过）
@pytest.mark.integration  # 需要外部服务
@pytest.mark.e2e        # 端到端流程

# JUnit tags
@Tag("slow")
@Tag("integration")
@Tag("e2e")
```

### C. 依赖版本

| 工具 | 版本 | 用途 |
|------|------|------|
| JUnit 5 | 5.10.x | Java 单元测试 |
| Mockito | 5.x | Java Mock |
| Testcontainers | 1.19.x | Java 集成测试容器 |
| ScalaTest | 3.2.17 | Scala 测试 |
| pytest | ≥ 7.4 | Python 测试 |
| pytest-cov | ≥ 4.1 | Python 覆盖率 |
| JaCoCo | 0.8.11 | Java 覆盖率 |
| Ruff | ≥ 0.1 | Python Linter |
| Checkstyle | 10.x | Java Linter |
| SpotBugs | 4.8.x | Java Bug 检测 |

---

> **维护者**: 基于 `docs/plans/2026-07-09-soc-platform-implementation.md` 中定义的 15 项设计决策 (D1-D15) 编写，确保每个决策在测试体系中有对应的验证点。
