# 多智能体分析 — 实施计划

## Checklist

### Step 1: 安装 anthropic SDK ✓

已安装 `anthropic==0.116.0`，已在 setup.py `install_requires`。

验证:
```bash
bigdata-sec-python/.venv/bin/python -c "import anthropic; print(anthropic.__version__)"
# 0.116.0
```

### Step 2: 新建 `bigdata_sec/agent/multi_agent.py` ✓

- `MultiAgentAnalyzer` 类（见 design.md）
- 3 个 agent 时序编排
- JSON 输出解析（直接 + code fence + regex 三重策略）
- 每 agent 3 次重试

### Step 3: 更新 `run_agent.py` ✓

- `run_llm_analysis()` → `run_multi_agent_analysis()`
- API key 优先级：`DEEPSEEK_API_KEY` > `ANTHROPIC_API_KEY` > 硬编码
- fallback 条件：agent 返回 `{"fallback": true}` 时走规则分析

### Step 4: 新建 `tests/test_multi_agent.py` ✓

测试内容（mock，不依赖外部 API key）：
- `test_format_events` — 事件格式化
- `test_format_task_info` — 任务信息格式化
- `test_parse_sections` — section 解析
- `test_parse_json` — JSON 解析（有效 / code fence / 嵌入 / 无效）
- `test_analyze_success` — 完整 3 轮 mock 调用
- `test_analyze_agent1_fails` — Agent 1 失败 → fallback
- `test_analyze_all_agents_section_fallback` — Agent 3 非 JSON → section 回退

### Step 5: 运行测试

```bash
cd bigdata-sec-python
bigdata-sec-python/.venv/bin/pip install anthropic  # 已安装
bigdata-sec-python/.venv/bin/pytest tests/test_multi_agent.py -v
# 同时验证现有测试不被破坏
bigdata-sec-python/.venv/bin/pytest tests/test_llm_agent.py -v -k "TestAnalysisResultChecker"
```

### Step 6: 手动 E2E 验证

```bash
# 有 API key（走 DeepSeek multi-agent）
cd bigdata-sec-python
bigdata-sec-python/.venv/bin/python bigdata_sec/agent/run_agent.py --input '{
  "task_id": 1,
  "index_type": "host",
  "total_events": 2,
  "events": [
    {"timestamp":"2026-07-12T10:00:00Z","device_id":"srv01","event_type":"LOGIN",
     "risk_level":"HIGH","src_ip":"10.0.0.1","dst_ip":"","user_name":"root","raw_fields":{}},
    {"timestamp":"2026-07-12T10:05:00Z","device_id":"srv01","event_type":"EXEC",
     "risk_level":"CRITICAL","src_ip":"10.0.0.1","dst_ip":"10.0.0.2",
     "user_name":"root","raw_fields":{}}
  ]
}'

# 无 API key（验证回退规则分析）
DEEPSEEK_API_KEY="" bigdata-sec-python/.venv/bin/python bigdata_sec/agent/run_agent.py --input '...同上...'
# 输出应含 "fallback": true
```

## 回滚点

- `run_agent.py` — 恢复 `run_llm_analysis()` 和 `from .llm_agent import LLMAgent`
- `multi_agent.py` — 删除即可
- 旧 `llm_agent.py` 未被修改

## 验证命令

```bash
# 1. 单元测试
bigdata-sec-python/.venv/bin/pytest tests/test_multi_agent.py -v

# 2. 现有测试不受影响（AnalysisResultChecker）
bigdata-sec-python/.venv/bin/pytest tests/test_llm_agent.py -v -k "TestAnalysisResultChecker"

# 3. 手动 E2E（有 API key）
bigdata-sec-python/.venv/bin/python bigdata_sec/agent/run_agent.py --input '<json>' | python -m json.tool

# 4. 手动 E2E（无 API key，验证回退）
DEEPSEEK_API_KEY="" bigdata-sec-python/.venv/bin/python bigdata_sec/agent/run_agent.py --input '<json>'
```

## 风险

| 风险 | 概率 | 影响 | 缓解 |
|------|------|------|------|
| DeepSeek Anthropic 兼容 API 不稳定 | 中 | 高 | 3 次重试 + _parse_json 三重策略 |
| 3 次 API 调用累计延迟 | 中 | 中 | 每 agent 限 4096 tokens，events 展示限 50 条 |
| API key 硬编码泄露 | 低 | 中 | 优先读 `DEEPSEEK_API_KEY` 环境变量 |
