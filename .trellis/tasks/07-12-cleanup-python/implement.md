# Implementation: 移除 Python 无用代码及包

## Execution Checklist

- [ ] **Step 1**: 删除孤立模块（6 个）
  - `bigdata_sec/agent/llm_agent.py`
  - `bigdata_sec/agent/multi_agent.py`
  - `bigdata_sec/preprocessing/log_normalizer.py`
  - `bigdata_sec/rules/threat_rule_engine.py`
  - `bigdata_sec/mining/scripts/bundle_generator.py`
  - `bigdata_sec/mining/scripts/mining_historical_diff.py`

- [ ] **Step 2**: 删除对应测试文件（5 个）
  - `tests/test_llm_agent.py`
  - `tests/test_multi_agent.py`
  - `tests/test_log_normalizer.py`
  - `tests/test_threat_rule_engine.py`
  - `tests/test_e2e_pipeline.py`

- [ ] **Step 3**: 清理保留模块中的死 import
  - `bigdata_sec/agent/langgraph_agent.py`: 移除 `InMemorySaver` import

- [ ] **Step 4**: 更新 `requirements.txt` — 移除 5 个包
  - `pandas>=2.0.0`
  - `numpy>=1.24.0`
  - `scikit-learn>=1.3.0`
  - `pyyaml>=6.0`
  - `pybloom-live>=3.0.0`

- [ ] **Step 5**: 重构 `setup.py`
  - `install_requires` 仅保留 `python-dotenv`
  - 移除 `extras_require['agent-scope']`
  - 保留 `extras_require['langgraph']`

- [ ] **Step 6**: 删除空 `__init__.py`
  - `bigdata_sec/rules/__init__.py`
  - `bigdata_sec/preprocessing/__init__.py`
  - `bigdata_sec/mining/scripts/__init__.py`

- [ ] **Step 7**: 验证——运行测试和 smoke test

## Validation Commands

```bash
cd bigdata-sec-python

# 运行所有保留的测试
pytest tests/ -v --tb=short

# 确认可导入关键模块
python -c "from bigdata_sec.agent.run_agent import main; print('OK')"
```

## Rollback Points

- **Step 1-2 前**: 删除的文件可通过 `git checkout -- <files>` 恢复
- **Step 4-5 前**: 编辑的文件可通过 `git checkout -- <file>` 恢复
- **整体回滚**: `git checkout -- bigdata-sec-python/`

## Risk / Notes

- `langgraph_agent.py` 中 `InMemorySaver` 未使用，删除后不影响功能
- `test_e2e_pipeline.py` 覆盖被删模块和 ReportGenerator，但 ReportGenerator 已有独立测试 `test_report_generator.py`
- Step 6 删除 `__init__.py` 前确认目录真正为空（不含非 .py 文件）
