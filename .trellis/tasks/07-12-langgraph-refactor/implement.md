# LangGraph 重构 — 实施计划

## Checklist

### Step 1: 安装依赖
```bash
bigdata-sec-python/.venv/bin/pip install "langgraph>=1.2.0" "langchain-openai>=0.3.0"
```

验证：
```bash
bigdata-sec-python/.venv/bin/python -c "import langgraph; print(langgraph.__version__)"
bigdata-sec-python/.venv/bin/python -c "from langchain_openai import ChatOpenAI; print('ok')"
```

### Step 2: 新建 `.env` + 更新 `.env.example`
- 创建 `bigdata-sec-python/.env`（从 `.env.example` 复制，填入真实 key）
- `.env.example` 变量名改为 `LLM_API_KEY` / `LLM_MODEL` / `LLM_BASE_URL`

### Step 3: 新建 `bigdata_sec/agent/langgraph_agent.py`
- `LangGraphAgent` 类
  - `__init__(self)` — 从环境变量读取 LLM 配置
  - `analyze(self, structured_input: dict) → dict` — 构建 state → `compiled_graph.invoke()` → 解析输出
- 3 个 node 函数：`threat_analyst(state)`, `risk_assessor(state)`, `report_writer(state)`
- StateGraph 构建 + 编译
- `_parse_json(text)` — JSON 解析（直接 / code fence / regex 三重策略）

### Step 4: 更新 `run_agent.py`
- `main()` 中统一 `load_dotenv()`
- `run_multi_agent_analysis()` → `run_langgraph_analysis()`
- 移除 `from .multi_agent import MultiAgentAnalyzer`
- 新增 `from .langgraph_agent import LangGraphAgent`
- 移除 `multi_agent.py` 中的重复 `load_dotenv()`

### Step 5: 更新 `setup.py`
- extras `langgraph`: 添加 `langgraph>=1.2.0` + `langchain-openai>=0.3.0`

### Step 6: 新建 `tests/test_langgraph_agent.py`
mock 测试（不依赖外部 API key）：
- `test_threat_analyst_node` — 单节点调用
- `test_risk_assessor_node` — 串接调用
- `test_report_writer_node` — JSON 生成
- `test_full_graph` — 完整图编排 mock 验证
- `test_parse_json` — JSON 解析（有效 / code fence / 嵌入 / 无效）
- `test_graph_fallback` — 图异常 → fallback

### Step 7: 更新 `tests/` 现有测试
- 确保 `test_multi_agent.py` 不变（旧代码保留）
- `AnalysisResultChecker` 测试不变

## 验证命令

```bash
# 1. 单元测试
bigdata-sec-python/.venv/bin/pytest tests/test_langgraph_agent.py -v

# 2. 现有测试不受影响
bigdata-sec-python/.venv/bin/pytest tests/test_multi_agent.py -v -k "TestAnalysisResultChecker or test_format"

# 3. 手动 E2E（有 API key）
cd bigdata-sec-python
.venv/bin/python bigdata_sec/agent/run_agent.py --input '{
  "task_id": 1,
  "index_type": "host",
  "total_events": 2,
  "events": [
    {"timestamp":"2026-07-12T10:00:00Z","device_id":"srv01","event_type":"LOGIN",
     "risk_level":"HIGH","src_ip":"10.0.0.1","dst_ip":"","user_name":"root"},
    {"timestamp":"2026-07-12T10:05:00Z","device_id":"srv01","event_type":"EXEC",
     "risk_level":"CRITICAL","src_ip":"10.0.0.1","dst_ip":"10.0.0.2",
     "user_name":"root"}
  ]
}'

# 4. 手动 E2E（无 .env，验证回退）
cd bigdata-sec-python && LLM_API_KEY="" .venv/bin/python bigdata_sec/agent/run_agent.py --input '<json>'
# 输出应含 "fallback": true
```

## 回滚点

- `run_agent.py` — 恢复 `run_multi_agent_analysis()` 和 `from .multi_agent import MultiAgentAnalyzer`
- `langgraph_agent.py` — 删除即可
- `.env` — 删除即可，代码回退后仍读环境变量
