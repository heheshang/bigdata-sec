# Incr2 — 15–20 索引扩展 + BF 优化 技术设计

## 1. 索引扩展设计

### 1.1 总架构

```
13 个新 JSON 映射文件 → bigdata-sec-es/mappings/
  │
  ├── init-es-templates.sh (glob 循环 — 自动发现，无需改动)
  │     → ES _index_template API (每索引独立 PUT)
  │
  └── 样本数据生成脚本 → bigdata-sec-python/scripts/generate_sample_data.py
        → ES bulk API (写入 sec-{type}-{date})
```

### 1.2 18 索引总览

| # | 索引 | 别名 | Shards | 域 | 备注 |
|---|------|------|--------|-----|------|
| 1 | sec-host-* | sec-host | 3 | Endpoint | 现有 |
| 2 | sec-network-* | sec-network | 5 | Network | 现有 |
| 3 | sec-app-* | sec-app | 3 | Application | 现有 |
| 4 | sec-audit-* | sec-audit | 3 | Audit | 现有 |
| 5 | sec-auth-* | sec-auth | 3 | Auth | 现有（需迁移命名） |
| 6 | sec-dns-* | sec-dns | 5 | Network | 新增 |
| 7 | sec-proxy-* | sec-proxy | 3 | Network | 新增 |
| 8 | sec-firewall-* | sec-firewall | 5 | Network | 新增 |
| 9 | sec-process-* | sec-process | 3 | Endpoint | 新增 |
| 10 | sec-file-* | sec-file | 3 | Endpoint | 新增 |
| 11 | sec-registry-* | sec-registry | 3 | Endpoint | 新增 |
| 12 | sec-cloud-* | sec-cloud | 5 | Cloud | 新增 |
| 13 | sec-container-* | sec-container | 3 | Cloud | 新增 |
| 14 | sec-kubernetes-* | sec-kubernetes | 3 | Cloud | 新增 |
| 15 | sec-threat-* | sec-threat | 3 | Threat Intel | 新增 |
| 16 | sec-alert-* | sec-alert | 3 | Threat Intel | 新增 |
| 17 | sec-vulnerability-* | sec-vuln | 3 | Threat Intel | 新增 |
| 18 | sec-email-* | sec-email | 3 | Email | 新增 |
| 19 | sec-dlp-* | sec-dlp | 3 | DLP | 新增 |

> 高流量索引（network, dns, firewall, cloud）设 5 shards，其余 3 shards。

### 1.3 公共字段模板

所有索引共享以下 `mappings.properties` 结构：

```json
{
  "@timestamp": { "type": "date" },
  "event_type": { "type": "keyword" },
  "risk_level": { "type": "keyword" },
  "device_id": { "type": "keyword" },
  "raw_log": { "type": "text", "index": false },
  "src_ip": { "type": "ip" },
  "dst_ip": { "type": "ip" },
  "hostname": { "type": "keyword" },
  "user_name": { "type": "keyword" },
  "message": { "type": "text" }
}
```

### 1.4 New Index Mappings

**sec-dns** (5 shards):
```
query (keyword), query_type (keyword), response_code (keyword),
answers (keyword), src_ip (ip), dst_ip (ip), protocol (keyword),
response_time_ms (integer)
```

**sec-proxy** (3 shards):
```
src_ip (ip), dst_url (keyword), http_method (keyword),
status_code (short), user_agent (keyword), bytes_sent (long),
bytes_received (long), content_type (keyword), category (keyword)
```

**sec-firewall** (5 shards):
```
src_ip (ip), dst_ip (ip), src_port (integer), dst_port (integer),
protocol (keyword), action (keyword), rule_name (keyword),
rule_id (keyword), bytes_sent (long), bytes_received (long)
```

**sec-process** (3 shards):
```
hostname (keyword), process_name (keyword), process_id (integer),
parent_process (keyword), parent_pid (integer), cmdline (keyword),
user_name (keyword), pid (integer), thread_id (integer)
```

**sec-file** (3 shards):
```
hostname (keyword), file_path (keyword), file_name (keyword),
file_hash (keyword), file_size (long), operation (keyword),
user_name (keyword), process_name (keyword)
```

**sec-registry** (3 shards):
```
hostname (keyword), key_path (keyword), value_name (keyword),
old_value (keyword), new_value (keyword), operation (keyword),
user_name (keyword), process_name (keyword)
```

**sec-cloud** (5 shards):
```
cloud_provider (keyword), account_id (keyword), region (keyword),
resource_type (keyword), resource_id (keyword), event_name (keyword),
source_ip (ip), user_identity (keyword), request_params (text, index: false),
response_status (keyword), error_code (keyword)
```

**sec-container** (3 shards):
```
cluster (keyword), namespace (keyword), pod (keyword),
container (keyword), image (keyword), action (keyword),
user_name (keyword), reason (keyword), hostname (keyword)
```

**sec-kubernetes** (3 shards):
```
cluster (keyword), namespace (keyword), resource_type (keyword),
resource_name (keyword), operation (keyword), user_name (keyword),
allowed (boolean), source_ip (ip), user_groups (keyword),
request_uri (keyword)
```

**sec-threat** (3 shards):
```
threat_id (keyword), ioc_type (keyword), ioc_value (keyword),
confidence (float), severity (keyword), source (keyword),
first_seen (date), last_seen (date), tags (keyword),
description (text), reference_url (keyword)
```

**sec-alert** (3 shards):
```
rule_id (keyword), rule_name (keyword), severity (keyword),
src_ip (ip), dst_ip (ip), user_name (keyword), hostname (keyword),
status (keyword), alert_type (keyword), tags (keyword),
description (text)
```

**sec-vulnerability** (3 shards):
```
hostname (keyword), cve_id (keyword), cvss_score (float),
severity (keyword), port (integer), service (keyword),
plugin_id (keyword), plugin_name (keyword), description (text),
solution (text), proof (text)
```

**sec-email** (3 shards):
```
sender (keyword), recipient (keyword), subject (keyword),
attachment_name (keyword), attachment_hash (keyword),
action (keyword), threat (keyword), message_id (keyword),
src_ip (ip), dst_ip (ip), size (long)
```

**sec-dlp** (3 shards):
```
user_name (keyword), device_id (keyword), rule_name (keyword),
data_type (keyword), action (keyword), severity (keyword),
content_snippet (keyword), src_ip (ip), destination (keyword),
file_name (keyword)
```

### 1.5 auth_log 迁移

字段映射：

| 当前 (ECS) | 迁移后 (压扁下划线) |
|------------|-------------------|
| @timestamp | @timestamp |
| event.type | event_type |
| source.ip | src_ip |
| destination.ip | dst_ip |
| host.name | hostname |
| auth.action | action |
| auth.user | user_name |
| auth.method | auth_method |
| auth.result | auth_result |
| auth.mfa_type | mfa_type |

## 2. BF 优化设计

### 2.1 CLI 参数新增

```python
parser.add_argument("--bf-error-rate", type=float, default=0.01,
    help="Bloom Filter false positive rate (default 0.01, range 0.001-0.05)")
```

### 2.2 FingerprintBloomFilter 改造

```python
class FingerprintBloomFilter:
    def __init__(self, capacity: int = 1_000_000, error_rate: float = 0.01):
        if not HAS_PYBLOOM:
            raise RuntimeError(
                "pybloom-live is required for production. "
                "Install: pip install pybloom-live"
            )
        self._bf = _PyBloomFilter(capacity=capacity, error_rate=error_rate)

    def __getstate__(self):
        """Efficient serialization for Spark broadcast."""
        return self._bf.to_base64()

    def __setstate__(self, state):
        """Efficient deserialization on executor."""
        self._bf = _PyBloomFilter.from_base64(state)
```

### 2.3 动态容量计算

```python
def _compute_capacity(row_count: int) -> int:
    if row_count < 100_000:
        return max(row_count * 3, 1000)
    elif row_count < 1_000_000:
        return row_count * 2
    else:
        return row_count * 1
```

### 2.4 基准测试框架

```bash
spark-submit benchmark_bloom_filter.py \
  --sizes 100K,1M,10M \
  --error-rates 0.001,0.01,0.05
```

输出四维报告：

```
Bloom Filter Benchmark Report
═══════════════════════════════
Baseline Size: 1,000,000 rows | Error Rate: 0.01

Build Time:      2.34s
Memory (Driver): 12.4 MB
Memory (Broadcast): 14.1 MB
Throughput:      1,234,567 rows/s
Actual FP Rate:  0.0098
```

## 3. 样本数据生成

`bigdata-sec-python/scripts/generate_sample_data.py`:

```bash
python generate_sample_data.py --index dns --count 100 --es-hosts localhost:9200
```

每个索引类型有专属的数据生成配置（字段名、值域、分布逻辑）。

## 4. 兼容性

- 现有 Incr1 生成的 `sec-auth-*` 索引数据不自动迁移（旧 mapping 仍可查询）
- 新建 `sec-auth-*` 索引使用新 mapping（压扁下划线）
- `init-es-templates.sh` 的 `PUT _index_template` 覆盖更新，旧模板立即替换
- Java/Python 消费层的回退链（`source.ip or src_ip`）保留，现有 auth 数据仍可读
