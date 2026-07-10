# Incr2 — 15–20 索引扩展 + BF 优化

## Goal

在 Incr1 的 5 核心索引基础上，扩展至 18 个 ES 安全索引（+13 新增），覆盖网络/端点/云/威胁情报/邮件完整安全域；优化 Bloom Filter 实现以支持大规模基线（>1M 行）。

## Resolved Decisions

### D1 — 索引范围
全部 13 个推荐索引实现，5 + 13 = 18 索引。

| 域 | 索引 | 数量 |
|---|---|---|
| Network | sec-dns, sec-proxy, sec-firewall | +3 |
| Endpoint | sec-process, sec-file, sec-registry | +3 |
| Cloud/Container | sec-cloud, sec-container, sec-kubernetes | +3 |
| Threat Intel | sec-threat, sec-alert, sec-vulnerability | +3 |
| Email/DLP | sec-email, sec-dlp | +2 |

### D2 — 字段命名标准
统一使用**压扁下划线**命名（`src_ip`, `event_type`, `hostname`）。
- `auth_log.json` 重写：ECS 点式 → 压扁下划线（`source.ip` → `src_ip`, `event.type` → `event_type` 等）
- 所有 13 个新索引默认用压扁下划线
- Java/Python 消费层已内置兼容（保留 `source.ip or src_ip` 回退链）

### D3 — BF 优化范围
实现 4 项 + 基准框架，跳过 UDF 性能优化：

| 维度 | 方式 | 复杂度 |
|---|---|---|
| FP rate 可配置 | `--bf-error-rate` CLI 参数 | 低 |
| 移除 set 回退 | 生产强制 `pybloom-live`，set 保留仅用于 dev | 低 |
| 容量计算动态化 | 根据行数分段调 capacity 乘数 | 低 |
| 广播序列化 | `__getstate__`/`__setstate__` 高效 pickling | 中 |
| 基准框架 | `benchmark_bloom_filter.py` 输出四维报告 | 中 |

## Background — Current State

- **ES 索引**: 5 核心 (host, network, app, audit, auth)
- **ILM**: 共享策略 (50GB/1d rollover → 30d warm → 180d delete)
- **命名**: 4 个压扁下划线 + auth 用 ECS 点式（已决议统一为压扁下划线）
- **BF**: `pybloom-live` 模式和 Python `set()` 回退共存，`set()` >1M 行 OOM 风险
- **发布**: `deploy/bin/init-es-templates.sh` 基于 glob 循环，新增 `.json` 自动发现

## Requirements

### R1 — 13 新索引模板 + auth_log 迁移
- 每个新索引: settings（shards/replicas/ILM）、mappings（`dynamic: strict`、公共字段 + 领域字段）、index_patterns
- auth_log.json 重写为压扁下划线
- `network_log.json` 5 shards 保持，高流量新索引（firewall, dns, cloud）也设 5 shards
- 公共字段强制: `@timestamp`, `event_type`, `risk_level`, `device_id`, `raw_log`

### R2 — 样本数据生成
- 每个新增索引有模拟样本数据生成脚本（用于 dev 调试）

### R3 — BF 性能优化
- `--bf-error-rate` CLI 参数（默认 0.01）
- 生产强制 `pybloom-live`，set 回退仅在 `pip install` 缺失时用于 dev
- 容量乘数按行数分段动态计算
- `FingerprintBloomFilter.__getstate__`/`__setstate__` 高效 pickling
- `benchmark_bloom_filter.py` 四维报告（Build Time, Memory, Throughput, FP Rate）

### R4 — 测试与验证
- 每个索引模板字段级别合规测试
- BF 基准测试运行通过并输出报告
- 现有 54 个 Python 测试 + Java 编译无回归

## Out of Scope

- UDF 性能优化（`rdd.mapPartitions` — 留给 Incr3）
- 报告二次下钻、分析师反馈
- 生产级 K8s 部署
- 认证/鉴权/Kerberos

## Acceptance Criteria

- [ ] 13 个新索引模板创建 + auth_log 迁移 → 共 18 索引
- [ ] `init-es-templates.sh` 18 模板全部部署成功
- [ ] auth_log.json 字段全部从 ECS 点式改为压扁下划线
- [ ] `--bf-error-rate` 参数生效，`mining_historical_diff.py` 可传入
- [ ] `benchmark_bloom_filter.py` 可运行并输出四维报告
- [ ] `pybloom-live` 加入 `requirements.txt`，无此包时 `mining_historical_diff.py` 给出明确提示
- [ ] 每个新增索引有样本数据生成脚本
- [ ] 全部现有测试通过（54 Python tests + Java compile）
