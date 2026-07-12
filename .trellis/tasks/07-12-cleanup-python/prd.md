# 移除 Python 无用代码及包

## Goal

清理 `bigdata-sec-python/` 中的无用依赖和死代码，降低维护成本和依赖冲突风险。

## Background

通过全库扫描确认以下清理目标：

### 未使用的依赖（4 个）

| 包 | 文件 | 证据 |
|---|------|------|
| `pandas>=2.0.0` | requirements.txt:3 | 未被任何 .py 文件 import |
| `numpy>=1.24.0` | requirements.txt:4 | 未被任何 .py 文件 import |
| `scikit-learn>=1.3.0` | requirements.txt:5 | 未被任何 .py 文件 import |
| `pyyaml>=6.0` | requirements.txt:8 | 未被任何 .py 文件 import |
| `pybloom-live>=3.0.0` | requirements.txt:11 | 仅被待删除模块引用 |

### 孤立的模块（6 个）

以下生产模块仅被测试文件引用，不在 `run_agent.py` 执行链中：

| 模块 | 仅被测试引用 |
|------|-------------|
| `bigdata_sec/agent/llm_agent.py` (122 行) | `test_llm_agent.py` |
| `bigdata_sec/agent/multi_agent.py` (222 行) | `test_multi_agent.py` |
| `bigdata_sec/preprocessing/log_normalizer.py` (138 行) | `test_log_normalizer.py` |
| `bigdata_sec/rules/threat_rule_engine.py` (211 行) | `test_threat_rule_engine.py` |
| `bigdata_sec/mining/scripts/bundle_generator.py` (431 行) | `test_e2e_pipeline.py` |
| `bigdata_sec/mining/scripts/mining_historical_diff.py` (425 行) | `test_e2e_pipeline.py` |

### 活跃执行链

`run_agent.py` 是唯一的生产入口：
```
run_agent.py → structurizer.py → models.py
             → langgraph_agent.py
             → analyzer.py
```

### 死 import（保留模块内的清理）

| 文件 | 行 | 问题 |
|------|---|------|
| `bigdata_sec/agent/langgraph_agent.py` | L8 | `InMemorySaver` 被 import 但从未使用 |

### setup.py 冗余

- `install_requires` 和 `extras_require['agent-scope']` 内容完全重复
- `agent-scope` extra 随模块删除无人使用

## Requirements

1. 从 `requirements.txt` 移除未使用的依赖包
2. 删除 6 个孤立模块及其仅与之关联的测试文件
3. 清理保留模块中的死 import（`InMemorySaver`）
4. 重构 `setup.py`：保持 `install_requires` 仅含 `python-dotenv`，移除 `agent-scope` extra，保留 `langgraph` extra
5. 运行测试确保活跃模块不受影响

## Acceptance Criteria

- [ ] `requirements.txt` 不再包含 pandas、numpy、scikit-learn、pyyaml、pybloom-live
- [ ] 6 个孤立模块及其对应测试文件被删除（`test_e2e_pipeline.py` 整体删除）
- [ ] `langgraph_agent.py` 不再 import `InMemorySaver`
- [ ] `setup.py` 清理后：`install_requires` 仅含 `python-dotenv`；`extras_require` 仅含 `langgraph`
- [ ] `pytest tests/` 对保留的测试全部通过
- [ ] `run_agent.py --help` 正常执行

## Out of Scope

- Java/Scala 模块（bigdata-sec-core, bigdata-sec-spark, bigdata-sec-es）
- `scripts/generate_sample_data.py`（独立 CLI 脚本）
- `benchmark/benchmark_bloom_filter.py`（独立 benchmark）
- `airflow/`（独立部署单元）
