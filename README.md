# BigData SOC 安全运营平台

企业级 SOC（安全运营中心）平台，支持分布式安全日志挖掘、威胁检测与 AI 研判分析。

## 架构概览

```
┌─────────────────────────────────────────────────────────────────────┐
│                         AI 研判应用层 (Python)                        │
│            LLM Agent · 数据结构化 · 跨索引关联 · 报告生成              │
├─────────────────────────────────────────────────────────────────────┤
│                      后端服务调度层 (Java/Spring Boot)                  │
│            REST API · 异步任务编排 · 状态机 · 超时管理 · 幂等性         │
├─────────────────────────────────────────────────────────────────────┤
│                      大数据计算层 (Scala/Spark)                        │
│          Spark 3.5 · Pipeline 编排 · LogIngest · Normalize · Match    │
├─────────────────────────────────────────────────────────────────────┤
│                         检索存储层 (ES + HDFS)                        │
│          ES 19 类索引 · 增量挖掘 · PIT Scroll · 证据压缩               │
├─────────────────────────────────────────────────────────────────────┤
│                      持久化数据层 (PostgreSQL)                         │
│          任务配置 · 执行状态 · 分析报告 · 审计日志 · 幂等性             │
└─────────────────────────────────────────────────────────────────────┘
```

## 项目结构

```
bigdata-sec/
├── bigdata-sec-core/                    # Java/Spring Boot 后端
│   ├── bigdata-sec-api/                 # REST API 层 (入口)
│   ├── bigdata-sec-common/              # 公共库 (ES客户端/证据压缩/指标)
│   ├── bigdata-sec-dal/                 # 数据访问层 (Flyway迁移)
│   ├── bigdata-sec-service/             # 业务服务层 (任务编排/状态机)
│   └── bigdata-sec-worker/              # Worker 模块 (占位)
│
├── bigdata-sec-spark/                   # Scala/Spark 大数据计算
│   └── src/main/scala/com/bigdata/sec/spark/
│       ├── pipeline/                    # Pipeline 编排框架
│       ├── jobs/                        # Spark 任务入口
│       └── output/                      # HDFS 路径构建
│
├── bigdata-sec-python/                  # Python AI 研判层
│   ├── bigdata_sec/agent/               # LLM Agent + 数据结构化
│   ├── bigdata_sec/preprocessing/       # 日志规范化
│   ├── bigdata_sec/rules/               # 威胁规则引擎
│   └── bigdata_sec/report/              # 报告生成
│
├── bigdata-sec-es/                      # Elasticsearch 配置
│   ├── mappings/                        # 4 类安全索引模板
│   └── ilm/                             # ILM 生命周期策略
│
├── deploy/                              # 部署脚本
│   ├── bin/                             # Spark 提交 / ES 初始化
│   ├── conf/                            # Spark 调优配置
│   ├── prometheus/                      # 监控与告警规则
│   └── grafana/                         # 可视化大盘
│
├── docker/                              # 本地开发环境
│   └── docker-compose.yml               # PostgreSQL + ES + Prometheus + Grafana
│
└── docs/                                # 文档
    └── test-full-link.md                # 全链路测试流程
```

## 技术栈

| 层 | 技术 | 版本 |
|----|------|------|
| AI 研判 | Python / Anthropic Claude API | 3.11 / claude-sonnet-4-20250514 |
| 后端服务 | Java / Spring Boot | 17 / 3.2.0 |
| 大数据计算 | Scala / Apache Spark | 2.12 / 3.5.0 |
| 检索引擎 | Elasticsearch | 8.11.0 |
| 数据库 | PostgreSQL | 16 |
| 分布式存储 | HDFS | 3.x |
| 资源管理 | YARN | Hadoop 3.x |
| 监控 | Micrometer → Prometheus → Grafana | — |
| 容错 | Resilience4j Circuit Breaker | 2.2.0 |
| 容器化 | Docker Compose | 3.8 |

## 任务生命周期

```mermaid
stateDiagram-v2
    [*] --> PENDING: 创建任务
    PENDING --> QUEUED: 提交到队列
    QUEUED --> RUNNING: 开始执行

    RUNNING --> AI_PENDING: 计算完成，待AI研判
    RUNNING --> SUCCESS: 无需AI研判
    RUNNING --> FAILED: 执行出错
    RUNNING --> CANCELLED: 用户终止
    RUNNING --> FAILED: 超时(2h)

    AI_PENDING --> DRILL_DOWN: 高风险 + 实体
    AI_PENDING --> PENDING_MANUAL_REVIEW: LLM不可用或含CRITICAL威胁
    AI_PENDING --> SUCCESS: AI研判通过
    AI_PENDING --> FAILED: 超时(30min)

    DRILL_DOWN --> AI_PENDING: 下钻完成，二次AI研判

    PENDING_MANUAL_REVIEW --> SUCCESS: 人工确认
    PENDING_MANUAL_REVIEW --> FAILED: 人工驳回

    PENDING --> CANCELLED: 用户取消
    QUEUED --> CANCELLED: 用户取消
    SUCCESS --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

## 快速开始

### 前置要求

- Java 17
- Docker & Docker Compose
- Python 3.11+
- Node.js (可选, 用于前端开发)
- 本地 ES 和 Kibana (可选)

### 1. 启动基础设施

```bash
docker compose -f docker/docker-compose.yml up -d postgres prometheus grafana
```

### 2. 配置环境变量

```bash
cp .env.example .env
# 编辑 .env，填入 CLAUDE_API_KEY 等密钥
```

### 3. 初始化 ES 索引模板

```bash
bash deploy/bin/init-es-templates.sh
```

### 4. 启动 API 服务

```bash
mvn spring-boot:run -pl bigdata-sec-core/bigdata-sec-api
```

### 5. 运行 Spark Pipeline (本地模式)

```bash
# 准备测试数据
echo '{"@timestamp":"2026-07-10T10:00:00Z","hostname":"srv01","event_type":"LOGIN","risk_level":"MEDIUM","src_ip":"10.0.0.1"}' > /tmp/test_logs.json

# 执行挖掘任务
bash deploy/bin/run-spark-local.sh \
  --taskId 1 \
  --indexType host \
  --sourcePath /tmp/test_logs.json \
  --basePath /tmp/sec-test
```

### 6. 运行 Python AI 研判

```bash
cd bigdata-sec-python
pip install -r requirements.txt
python -m pytest tests/ -v
```

## API 参考

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/api/v1/tasks` | 创建任务 (支持 `Idempotency-Key` 头) |
| POST | `/api/v1/tasks/{id}/start` | 启动任务 |
| POST | `/api/v1/tasks/{id}/cancel` | 取消任务 |
| GET | `/api/v1/tasks/{id}` | 查询任务详情 |
| GET | `/api/v1/tasks` | 分页查询任务列表 |
| GET | `/api/v1/reports` | 查询报告列表 |
| GET | `/api/v1/reports/{id}` | 查询报告详情 |
| POST | `/api/v1/tasks/{id}/review` | 人工审核通过 |
| POST | `/api/v1/tasks/{id}/reject` | 人工审核驳回 |

## 关键设计决策 (D1-D15)

| 决策 | 方案 | 说明 |
|------|------|------|
| D1 | Flyway 版本化迁移 | 所有 DDL 通过 Flyway 管理 |
| D2 | ILM 生命周期 | 30d 热 → 90d 温 → 180d 删除 |
| D3 | 环境变量密钥 | .env 文件不提交仓库 |
| D4 | 零行检测 | 空数据中止/告警/跳过可配置 |
| D5 | Delta 游标持久化 | PostgreSQL 存储，重启不丢失 |
| D6 | PIT + search_after | 突破 ES 10k 分页限制 |
| D7 | Circuit Breaker | Resilience4j + 有界线程池 |
| D8 | 幂等性 Key | 24h 内重复请求返回已有 ID |
| D9 | 超时机制 | RUNNING 2h / AI_PENDING 30min |
| D10 | Cancel Kill Spark | YARN REST API 终止应用 |
| D11 | 截断审计 | 记录高风险丢失数 |
| D12 | LLM 重试+降级 | 3 次重试 → PENDING_MANUAL_REVIEW |
| D13 | CRITICAL 审核门禁 | 高风险不自动发布 |
| D14 | 本地模式 | Spark local[*] 开发支持 |
| D15 | 可观测性 | Micrometer + Prometheus + Grafana |

## 测试

### Python 单元测试状态 (2026-07-12)

```
308 passed, 6 skipped in 0.64s
```

详细测试策略见 [docs/test-full-link.md](docs/test-full-link.md)，涵盖：

- **Java 单元测试**: JUnit 5 + Mockito (状态机/ES索引/证据压缩/Delta挖掘)
- **Scala 单元测试**: ScalaTest (Pipeline编排/Stage组合/CLI解析)
- **Python 单元测试**: pytest (日志规范化/威胁规则/LLM Agent/报告生成)
- **集成测试**: Testcontainers (ES/PG 中间件)
- **端到端测试**: SpringBootTest (API → 状态机 → Spark → AI → 报告)

## 部署

```bash
# YARN 模式提交 Spark 任务
bash deploy/bin/submit-spark-job.sh <taskId> <indexType>

# ES 模板初始化
bash deploy/bin/init-es-templates.sh

# 生产优化配置
deploy/conf/spark-defaults.conf  # AQE/压缩/Shuffle 调优
```

## 许可证

MIT
