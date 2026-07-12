# LangGraph 多智能体分析 — 设计文档

## Architecture

```
Java PythonAgentClient
  │  python3 run_agent.py --input <json>
  ▼
run_agent.py  (入口，不变)
  ├─ load_dotenv() — 统一加载 .env
  ├─ build_structured_input(raw)  [Structurizer, 不变]
  ├─ run_langgraph_analysis(structured_input)     ← 新增
  │   ├─ LangGraphAgent(llm_config_from_env)
  │   │   └─ compiled_graph.invoke(initial_state)
  │   │       ├─ node: threat_analyst  → ChatOpenAI call
  │   │       ├─ node: risk_assessor   → ChatOpenAI call (含前节点输出)
  │   │       └─ node: report_writer   → ChatOpenAI call (输出 5 字段 JSON)
  │   └─ return final JSON
  ├─ 成功 → print(json.dumps(analysis))
  └─ 失败/fallback → run_rule_analysis() → print()
```

## LangGraph State Schema

```python
class AgentState(TypedDict):
    # Input
    events_str: str          # formatted events text
    task_info: str           # task metadata text
    total_events: int

    # Intermediate (populated by nodes)
    threat_analysis: str     # Agent 1 output
    risk_assessment: str     # Agent 2 output

    # Final output
    final_report: dict       # Agent 3 output (parsed 5-field JSON)
```

## Graph Topology

```
START → threat_analyst → risk_assessor → report_writer → END
```

### Node: `threat_analyst`
- **System**: "You are a Senior SOC Security Analyst..."
- **Input**: `task_info` + `events_str`
- **Output**: THREAT_SUMMARY + ATTACK_CHAIN
- **State write**: `threat_analysis` field

### Node: `risk_assessor`
- **System**: "You are a Security Risk Architect..."
- **Input**: `task_info` + `events_str` + `threat_analysis` (from prior node)
- **Output**: RISK_ASSESSMENT + AFFECTED_ASSETS
- **State write**: `risk_assessment` field

### Node: `report_writer`
- **System**: "You are a Security Report Editor... Output ONLY valid JSON"
- **Input**: `task_info` + `threat_analysis` + `risk_assessment`
- **Output**: Complete 5-field JSON
- **State write**: `final_report` field

## LLM Configuration

```python
from langchain_openai import ChatOpenAI

llm = ChatOpenAI(
    model=os.environ["LLM_MODEL"],
    api_key=os.environ["LLM_API_KEY"],
    base_url=os.environ["LLM_BASE_URL"],
    max_tokens=4096,
)
```

## .env 方案

| 变量 | 说明 | 默认值 |
|------|------|--------|
| `LLM_API_KEY` | API 密钥 | — |
| `LLM_MODEL` | 模型名 | `deepseek-v4-flash` |
| `LLM_BASE_URL` | API 端点 | `https://api.deepseek.com/anthropic` |

- `run_agent.py` 的 `main()` 中统一调用 `load_dotenv()`
- `.env` 文件位于 `bigdata-sec-python/.env`
- `.env.example` 作为模板
- 移除 `multi_agent.py` 和 `run_agent.py` 中的重复 `load_dotenv()` 调用

## Error Handling

```
LangGraphAgent.analyze()
  ├─ StateGraph.invoke() 异常 → logger.warning + return None
  ├─ Node 内 ChatOpenAI 调用异常 → 返回 None（让图继续但最终标记失败）
  ├─ report_writer 输出非 JSON → _parse_json 三重策略
  └─ 解析失败 → return {"error": "...", "fallback": true}

run_agent.py main():
  └─ 返回 fallback → run_rule_analysis()
```

## Output Contract（不变）

```json
{
  "THREAT_SUMMARY": "...",
  "ATTACK_CHAIN": "...",
  "RISK_ASSESSMENT": "...",
  "AFFECTED_ASSETS": "...",
  "RECOMMENDATIONS": "...",
  "requires_manual_review": false
}
```

Fallback 输出含 `"fallback": true`。

## Dependencies

- `langgraph>=1.2.0` — StateGraph
- `langchain-openai>=0.3.0` — ChatOpenAI adapter (for DeepSeek compatibility)
- `python-dotenv>=1.0.0` — 已在 setup.py 中

以上通过 extras `langgraph` 安装。

## 与旧方案对比

| 项目 | 旧 (MultiAgentAnalyzer) | 新 (LangGraphAgent) |
|------|------------------------|---------------------|
| 编排方式 | 手写 for 循环 3 次调用 | LangGraph StateGraph |
| 状态管理 | 局部变量传递 | TypedDict state + reducer |
| LLM 调用 | `anthropic.Anthropic` SDK | `langchain_openai.ChatOpenAI` |
| 可观测性 | logging 手动打点 | LangGraph stream/interrupt 原生支持 |
| 错误恢复 | 每 agent 3 次重试 | 图级 exception catch |
| API 配置 | 散落各处 + 硬编码 | 统一 .env |

## Rollback

- 恢复 `run_agent.py` 中 `run_langgraph_analysis()` → 旧 `run_multi_agent_analysis()`
- 删除 `langgraph_agent.py`
- 旧 `multi_agent.py` 未修改可随时切回
