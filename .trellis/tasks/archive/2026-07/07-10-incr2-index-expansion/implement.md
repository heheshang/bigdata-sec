# Incr2 — 15–20 索引扩展 + BF 优化 实施计划

## 实施顺序

依赖关系: A → B → C → D (各 phase 内可并行)

---

## Phase A: 基础依赖

### Step A1: requirements.txt 加入 pybloom-live

**文件:**
- `bigdata-sec-python/requirements.txt` 追加 `pybloom-live>=3.0.0`

**验证:**
```bash
pip install pybloom-live
python -c "from pybloom_live import BloomFilter; print('OK')"
```

---

## Phase B: ES 索引扩展 (13 新索引 + auth_log 迁移)

### Step B1: auth_log.json 重写 (ECS → 压扁下划线)

**文件:**
- `bigdata-sec-es/mappings/auth_log.json` (重写)

将字段 `event.type` → `event_type`, `source.ip` → `src_ip`, `destination.ip` → `dst_ip`, `host.name` → `hostname`, `auth.action` → `action`, `auth.user` → `user_name`, `auth.method` → `auth_method`, `auth.result` → `auth_result`, `auth.mfa_type` → `mfa_type`

**验证:**
```bash
# 验证 JSON 有效
python -c "import json; json.load(open('bigdata-sec-es/mappings/auth_log.json'))"
# 验证不再含 ECS 点式字段
! grep -q 'source\.ip\|event\.type\|host\.name\|auth\.action\|auth\.user' bigdata-sec-es/mappings/auth_log.json
```

### Step B2: 13 个新索引模板 JSON

**文件:** `bigdata-sec-es/mappings/{dns,proxy,firewall,process,file,registry,cloud,container,kubernetes,threat,alert,vulnerability,email,dlp}_log.json`

每个文件按 design.md §1.4 定义的字段创建。

**验证:**
```bash
# 检查所有 JSON 语法
for f in bigdata-sec-es/mappings/*.json; do python -c "import json; json.load(open('$f'))"; echo "$f OK"; done
# 检查公共字段存在
python -c "
import json, glob, os
for f in glob.glob('bigdata-sec-es/mappings/*.json'):
    m = json.load(open(f))
    props = m['template']['mappings']['properties']
    for field in ['@timestamp','event_type','risk_level','device_id']:
        assert field in props, f'{os.path.basename(f)} missing {field}'
    assert 'raw_log' in props, f'{os.path.basename(f)} missing raw_log'
print('All templates valid')
"
```

### Step B3: 样本数据生成脚本

**文件:**
- `bigdata-sec-python/scripts/generate_sample_data.py` (新建)

支持 `--index <type>` 参数，为每个索引生成符合其 mapping schema 的模拟数据。

**验证:**
```bash
python bigdata-sec-python/scripts/generate_sample_data.py --index dns --count 10
# 验证输出 JSON 行
```

---

## Phase C: BF 优化

### Step C1: CLI 参数 `--bf-error-rate`

**文件:** `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py`

- 新增 `--bf-error-rate` 参数 (type=float, default=0.01)
- 传给 `FingerprintBloomFilter(error_rate=args.bf_error_rate)`

**验证:**
```bash
python bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py --help 2>&1 | grep bf-error-rate
```

### Step C2: 移除 set 回退

**文件:** `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py`

- `HAS_PYBLOOM = False` 时 `raise RuntimeError("pybloom-live required")`
- 保留 `set` 回退仅用于 `_PYTEST_SESSION` 环境变量兜底

**验证:**
```bash
# 在无 pybloom-live 的环境验证报错
pip uninstall -y pybloom-live
python -c "from bigdata_sec.mining.scripts.mining_historical_diff import FingerprintBloomFilter; f = FingerprintBloomFilter()" 2>&1 | grep -q "pybloom-live"
pip install pybloom-live
```

### Step C3: 动态容量计算

**文件:** `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py`

- 实现 `_compute_capacity(row_count)` 分段逻辑

**验证:**
```bash
python -c "
from bigdata_sec.mining.scripts.mining_historical_diff import _compute_capacity
assert _compute_capacity(100) == 1000       # < 100K: max(*3, 1000)
assert _compute_capacity(500_000) == 1_000_000  # < 1M: *2
assert _compute_capacity(10_000_000) == 10_000_000  # >= 1M: *1
print('All capacity checks pass')
"
```

### Step C4: 广播序列化优化

**文件:** `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py`

- `FingerprintBloomFilter.__getstate__` 返回 `self._bf.to_base64()`
- `FingerprintBloomFilter.__setstate__` 从 base64 重建

**验证:**
```bash
python -c "
from bigdata_sec.mining.scripts.mining_historical_diff import FingerprintBloomFilter
bf = FingerprintBloomFilter(capacity=1000, error_rate=0.01)
bf.add('test')
state = bf.__getstate__()
bf2 = FingerprintBloomFilter.__new__(FingerprintBloomFilter)
bf2.__setstate__(state)
assert 'test' in bf2
print('Serialization OK')
"
```

---

## Phase D: 基准测试 + 测试

### Step D1: 基准测试脚本

**文件:**
- `bigdata-sec-python/benchmark/benchmark_bloom_filter.py` (新建)

输出 CSV 格式四维报告: Build Time, Memory, Throughput, FP Rate

**验证:**
```bash
python bigdata-sec-python/benchmark/benchmark_bloom_filter.py --sizes 1000,10000 --error-rates 0.01
# 验证输出包含 4 列
```

### Step D2: 索引模板合规测试

**文件:**
- `tests/test_index_templates.py` (新建)

验证每个 json 映射文件:
- 公共字段齐全
- `dynamic: strict`
- ILM 配置正确

**验证:**
```bash
cd bigdata-sec-python && python -m pytest tests/test_index_templates.py -v
```

### Step D3: 回归测试

**验证:**
```bash
cd bigdata-sec-python && python -m pytest tests/ -v --ignore=tests/test_llm_agent.py
cd bigdata-sec-core && mvn compile test -q
```

---

## Elapsed Time Estimate

| Phase | 步骤 | 估时 |
|-------|------|------|
| A | pybloom-live 依赖 | 0.1h |
| B1 | auth_log 迁移 | 0.3h |
| B2 | 13 新索引模板 | 2h |
| B3 | 样本数据生成 | 1h |
| C1 | BF error rate CLI 参数 | 0.5h |
| C2 | 移除 set 回退 | 0.3h |
| C3 | 动态容量计算 | 0.3h |
| C4 | 广播序列化 | 0.5h |
| D1 | 基准测试脚本 | 1.5h |
| D2 | 索引模板测试 | 0.5h |
| D3 | 回归测试 | 0.3h |
| **Total** | | **7.3h** |

## Rollback

- **B1 (auth_log 迁移)**: 回退 auth_log.json 到 ECS 点式版本
- **B2 (新索引)**: 删除对应 `.json` 文件，`init-es-templates.sh` 自动跳过
- **C1–C4 (BF 优化)**: 回退 `mining_historical_diff.py`
- **D1 (基准)**: 删除 `benchmark/` 目录
