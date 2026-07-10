# Incr1 — 最小闭环验证 实施计划

## 实施顺序

每个步骤有明确的验证命令，通过后方可继续下一步。

---

### Step 1: ES 第 5 索引 — auth_log

**文件:**
- `bigdata-sec-es/mappings/auth_log.json` (新建)
- `deploy/bin/init-es-templates.sh` (新增 auth 模板推送)

**验证:**
```bash
# 启动 ES
docker compose -f docker/docker-compose.yml up -d elasticsearch
# 推送模板
bash deploy/bin/init-es-templates.sh
# 验证索引模板存在
curl -s http://localhost:9200/_index_template/sec-auth | jq .
# 写入测试文档
curl -s -XPOST http://localhost:9200/sec-auth-2026-07-10/_doc -H 'Content-Type: application/json' -d '{"@timestamp":"2026-07-10T12:00:00Z","event.type":"auth","source.ip":"10.1.2.3","host.name":"srv-01","message":"login success","auth.action":"login","auth.user":"admin","auth.result":"success"}'
# 查询验证
curl -s http://localhost:9200/sec-auth-2026-07-10/_search | jq '.hits.total.value'
```

**风险点:** 无 — 纯新增配置，不影响现有 4 索引

---

### Step 2: Airflow Dev 环境

**文件:**
- `docker/docker-compose.airflow.yml` (新建)
- `bigdata-sec-python/airflow/requirements.txt` (新建)
- `bigdata-sec-python/airflow/Dockerfile` (新建，可选)

**Airflow Compose 要点:**
- 独立 PG 服务 `airflow-db`
- CeleryExecutor (dev 可用 LocalExecutor 简化)
- 挂载 `bigdata-sec-python/airflow/dags/` 到 Airflow 容器内
- 端口: webserver 8081

**验证:**
```bash
docker compose -f docker/docker-compose.airflow.yml up -d
# 等待 Airflow 就绪
curl -s http://localhost:8081/api/v1/health
# 验证 DAG 列表加载
curl -s http://localhost:8081/api/v1/dags | jq '.dags[].dag_id'
```

**风险点:** Airflow 版本与现有 Python 依赖冲突 — 用独立 requirements.txt 隔离

---

### Step 3: PySpark 历史差集脚本

**文件:**
- `bigdata-sec-python/mining/scripts/mining_historical_diff.py` (新建)
- `bigdata-sec-python/mining/scripts/bloom_filter_utils.py` (新建)
- `bigdata-sec-python/mining/tests/test_mining_historical_diff.py` (新建)

**实现要点:**
1. CLI 参数解析 (argparse): `--index`, `--es-hosts`, `--window-start`, `--window-end`, `--baseline-date`, `--fingerprint-fields`, `--output-dir`
2. ES 数据读取: `spark.read.format("es").option("es.nodes", ...)`
3. 基线读取: `spark.read.parquet(baseline_path)`
4. Bloom Filter 构建: `pyspark.sql.functions` 或 `sparkml` 方式
5. left_anti_join + 输出
6. 模板化设计: 指纹字段通过参数传入，不同索引可复用同一脚本

**验证:**
```bash
# 准备测试基线 (HDFS 本地文件系统模拟)
mkdir -p /tmp/hdfs_data/baseline/host/dt=2026-07-09/
# 用现有数据生成 Parquet
# ... (准备脚本)

# 本地模式运行
spark-submit --master local[2] \
  bigdata-sec-python/mining/scripts/mining_historical_diff.py \
  --index host \
  --es-hosts localhost:9200 \
  --window-start 2026-07-10T00:00:00Z \
  --window-end 2026-07-10T01:00:00Z \
  --baseline-date 2026-07-09 \
  --fingerprint-fields src_ip,dest_ip,event_type \
  --output-dir /tmp/hdfs_data/bundles/test-task-001/

# 验证输出
ls /tmp/hdfs_data/bundles/test-task-001/host/
cat /tmp/hdfs_data/bundles/test-task-001/host/*.json | head -5
```

**风险点:**
- es-hadoop connector 版本兼容性 → 用现有 ES 8.11 connector
- dev 环境无 HDFS → 用本地文件系统模拟

---

### Step 4: Agent-bundle 生成 (PySpark 内)

**文件:**
- `bigdata-sec-python/mining/scripts/bundle_generator.py` (新建)
- `bigdata-sec-python/mining/tests/test_bundle_generator.py` (新建)

**实现要点:**
1. 输入: 差集 DataFrame (含公共字段 + 索引专属字段)
2. 实体聚合: `df.groupBy("entity_type", "entity_value")`
   - entity_type: 优先 src_ip, 降级 hostname, 降级 user
3. 时序排序: `df.orderBy("ts")`
4. 冗余消除: 相邻 60s 内相同 (event_type, src, dst) 归并
5. bundle 大小控制: 单 bundle max 100 events / 10KB, 超出则分裂
6. 输出: 每个实体一个 JSON 文件

**验证:**
```bash
# 单元测试
cd bigdata-sec-python && python -m pytest tests/test_bundle_generator.py -v

# 集成测试: 生成样本差集数据 → bundle 输出 → 验证 schema
python -c "
from bigdata_sec.mining.bundle_generator import BundleGenerator
# 构造测试 DataFrame ...
"
```

**风险点:** 实体分组键选择影响 bundle 质量 — 初始用 src_ip 为主键，配置化

---

### Step 5: Airflow DAG

**文件:**
- `bigdata-sec-python/airflow/dags/threat_hunt_pipeline.py` (新建)

**实现要点:**
1. DAG 参数化: 通过 `DAG conf` 传入 task_id, indices, window, callback_url
2. TaskGroup `parallel_mining`: 动态生成 N 个 spark-submit 节点
3. 每个节点: BashOperator 执行 `spark-submit mining_historical_diff.py ...`
4. 聚合检查: PythonOperator 验证所有索引 bundle 目录存在且非空
5. 回调: SimpleHttpOperator → `POST {callback_url}?status=mining_done`
6. 失败处理: 单个索引失败不影响其他索引 (trigger_rule=all_done)

**验证:**
```bash
# 触发 DAG
curl -s -XPOST http://localhost:8081/api/v1/dags/threat_hunt_pipeline/dagRuns \
  -H 'Content-Type: application/json' \
  -d '{"conf": {"task_id":"test-001","indices":["host","auth"],"window_start":"...","window_end":"...","baseline_date":"2026-07-09","callback_url":"http://host.docker.internal:8080/api/v1/hunt/tasks/test-001/callback"}}'

# 查看 DAG 运行状态
curl -s http://localhost:8081/api/v1/dags/threat_hunt_pipeline/dagRuns | jq
```

**风险点:** Docker 网络 — 容器内需访问 host Java 服务，用 `host.docker.internal`

---

### Step 6: Java 服务 — AirflowClient + HdfsBundleReader

**文件:**
- `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/pipeline/AirflowClient.java` (新建)
- `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/evidence/HdfsBundleReader.java` (新建)
- `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/evidence/AgentBundleService.java` (新建)
- `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/dto/DagRunResponse.java` (新建)
- `bigdata-sec-core/bigdata-sec-api/src/main/java/com/bigdata/sec/api/controller/CallbackController.java` (新建)
- 单元测试: 对应文件新建 `*Test.java`

**AirflowClient:** (RestTemplate 封装)
- `triggerDag(String dagId, Map<String,Object> conf) → String dagRunId`
- `getDagRunStatus(String dagId, String dagRunId) → DagRunState (queued/running/success/failed)`
- `getTaskInstances(String dagId, String dagRunId) → List<TaskInstance>`

**HdfsBundleReader:**
- 读取 HDFS `/bundles/{taskId}/` 下所有 JSON 文件
- 去重合并为统一数组供 AI 研判
- 返回 `List<AgentBundle>`

**AgentBundleService:**
- 编排: 收到 callback → HdfsBundleReader → PythonAgentClient → TaskConfigService 更新报告

**CallbackController:**
- `POST /api/v1/hunt/tasks/{id}/callback`
- HMAC 签名验证
- 状态流转: RUNNING → AI_PENDING

**验证:**
```bash
cd bigdata-sec-core && mvn compile test -pl bigdata-sec-service -am
```

**风险点:**
- Airflow REST API URL 依赖环境配置 → Spring Profile 管理
- HDFS 路径 Java 读取 → dev 用本地文件路径代替

---

### Step 7: 回调处理 + AI 研判触发

**文件:** (修改现有)
- `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/task/TaskOrchestrator.java` (修改)
- `bigdata-sec-core/bigdata-sec-service/src/main/java/com/bigdata/sec/service/agent/PythonAgentClient.java` (修改)

**改动:**
1. TaskOrchestrator: 新增 `onMiningDone(String taskId)` 入口，由 CallbackController 调用
2. PythonAgentClient: 增加从 HDFS bundle 路径读取 JSON 的能力（当前是单文件输入）

**验证:**
```bash
# 单元测试验证状态流转
mvn test -pl bigdata-sec-service -am -Dtest=TaskStateMachineTest

# 集成: 模拟 callback → 触发 Python Agent → 读取 bundle → 生成报告
```

---

### Step 8: 跨索引安全报告增强

**文件:**
- `bigdata-sec-python/bigdata_sec/report/report_generator.py` (修改)
- `bigdata-sec-python/bigdata_sec/report/templates/markdown_template.py` (修改)

**改动:**
1. 报告新增 "跨索引证据链" 章节
2. 正文中关联引用格式: `[索引A:事件ID] → [索引B:事件ID]`
3. bundle 的 timeline 中标注 index 归属

**验证:**
```bash
cd bigdata-sec-python && python -m pytest tests/test_report_generator.py -v
# 检查报告输出包含跨索引证据链章节
```

---

### Step 9: 基础 CI

**文件:**
- `.github/workflows/ci.yml` (新建)

**内容:**
- Java: `mvn compile`, `mvn test`
- Python: `pip install`, `pytest`, `flake8`
- 仅触发: push to main, PR to main

**验证:**
```bash
# 本地模拟 Java CI
mvn clean compile test
# 本地模拟 Python CI
cd bigdata-sec-python && pip install -e . && python -m pytest tests/ && flake8 bigdata_sec/
```

---

### Step 10: E2E 集成测试

**文件:**
- `bigdata-sec-python/tests/test_e2e_pipeline.py` (新建)

**测试场景:**
1. 启动所有 Docker 服务 (PG + ES + Airflow)
2. 写入 5 个索引的模拟日志到 ES (每个索引 50-100 条, 包含一些已知异常)
3. 调用 Java API 创建狩猎任务
4. 轮询等待任务完成 (或触发 Airflow DAG)
5. 验证 agent-bundle 文件产生
6. 验证 AI 研判产生报告
7. 验证报告包含跨索引证据链

**验证:**
```bash
cd bigdata-sec-python && python -m pytest tests/test_e2e_pipeline.py -v --timeout=300
```

---

## 风险矩阵

| # | 风险 | 影响 | 概率 | 缓解措施 |
|---|------|------|------|---------|
| R1 | Airflow Docker 环境网络不通 | 编排不可用 | M | 用 host.docker.internal; 备选: Airflow 容器内运行 spark local |
| R2 | ES connector 版本不匹配 | 数据读取失败 | L | 锁定 es-spark 8.11.0 版本 |
| R3 | PySpark Bloom Filter 内存不足 | OOM | M | 用 Approximate Bloom Filter, 可调 false positive rate |
| R4 | Agent-bundle schema 与 LLM 预期不匹配 | AI 分析质量差 | M | Prompt template 随 bundle schema 同步更新 |
| R5 | dev 环境无 YARN/HDFS | 无法模拟生产 | H | 本地文件系统 + Spark local 模式 |
| R6 | 回调签名验证与 Airflow 不配合 | 回调失败 | L | HMAC secret 通过 DAG conf 传入 |

## Rollback 策略

- **Step 1 (auth_log 索引)**: 删除 `sec-auth-*` 索引模板，不影响其他索引
- **Step 2 (Airflow dev)**: `docker compose -f docker-compose.airflow.yml down`，业务无影响
- **Step 3-4 (PySpark 脚本)**: 新增文件，不影响现有 Scala/Java/Python 代码
- **Step 5 (DAG)**: 删除 DAG 文件，Airflow 自动移除
- **Step 6-7 (Java 改动)**: 回退代码，重新部署
- **Step 8 (报告模板)**: 回退 report_generator.py 到上一个版本

## Elapsed Time Estimate

| Step | 内容 | 估时 |
|------|------|------|
| 1 | ES auth_log 索引 | 0.5h |
| 2 | Airflow dev 环境 | 1h |
| 3 | PySpark 差集脚本 | 3h |
| 4 | Agent-bundle 生成 | 2h |
| 5 | Airflow DAG | 1.5h |
| 6 | Java AirflowClient + BundleReader | 2.5h |
| 7 | Callback + AI 触发 | 1h |
| 8 | 跨索引报告增强 | 1h |
| 9 | Base CI | 0.5h |
| 10 | E2E 测试 | 1.5h |
| **Total** | | **14.5h** |
