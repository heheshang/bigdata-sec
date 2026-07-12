# LangGraph 重构多智能体编排 + .env 配置统一

## Goal

1. 将 `bigdata_sec/agent/multi_agent.py` 手写 3-agent 时序编排（Threat Analyst → Risk Assessor → Report Writer）重构为 LangGraph StateGraph 图编排
2. 将 `API_KEY` / `MODEL` / `BASE_URL` 统一放到 `.env` 使用 `python-dotenv` 加载，消除代码内硬编码回退 key

## Background

当前架构：
- `multi_agent.py` 的 `MultiAgentAnalyzer` 手动依次调用 `anthropic.Anthropic` API 3 次
- API key 优先级：`DEEPSEEK_API_KEY` > `ANTHROPIC_API_KEY` > 硬编码 `sk-915acdc627564fa69a409ada729e9abe`
- 没有图编排、无状态管理、无 checkpoint/可观测性
- `.env.example` 已存在但 `run_agent.py` 和 `multi_agent.py` 各自 `load_dotenv()`，加载逻辑重复

## Requirements

| ID | 需求 | 验收 |
|----|------|------|
| R1 | 新建 `bigdata_sec/agent/langgraph_agent.py`，使用 `langgraph.StateGraph` 定义 3 个 node（`threat_analyst` / `risk_assessor` / `report_writer`），时序执行 | AC1 |
| R2 | LangGraph State 通过 TypedDict 定义，包含事件、中间结果、最终输出 | AC1 |
| R3 | LLM 调用通过 `langchain_openai.ChatOpenAI`（兼容 DeepSeek API），配置从 `.env` 读取 | AC2 |
| R4 | 统一 `.env` 变量名：`LLM_API_KEY` / `LLM_MODEL` / `LLM_BASE_URL`，在 `run_agent.py` 入口处统一加载 | AC3 |
| R5 | 移除代码内硬编码 API key，无 `.env` 或无 key 时走规则回退 | AC3 |
| R6 | 保留规则回退：LangGraph / LLM 不可用时 fallback 到 `run_rule_analysis()`，输出含 `fallback: true` | AC3 |
| R7 | 入口保持 `run_agent.py --input <json>`，不改变 Java `PythonAgentClient` 调用方式 | AC1 |
| R8 | 将 `langgraph>=1.2` + `langchain-openai>=0.3` 加入 `setup.py` extras | AC4 |
| R9 | 错误处理：catch 所有 LangGraph / LLM 异常 → fallback + logger.warning | AC3 |
| R10 | 更新测试：新建 `test_langgraph_agent.py`，mock LLM 调用验证图流程 | AC5 |

## Acceptance Criteria

- [ ] AC1: `run_agent.py --input '<json>'` 完成 LangGraph StateGraph 编排，输出标准 5 字段 JSON 到 stdout
- [ ] AC2: `.env` 中配置的 `LLM_API_KEY` / `LLM_MODEL` / `LLM_BASE_URL` 生效，LLM 调用成功
- [ ] AC3: `.env` 缺失或 API 调用失败时自动回退到规则引擎（输出含 `fallback: true`）
- [ ] AC4: `pip install -e .[langgraph]` 可安装所有新依赖
- [ ] AC5: `pytest tests/test_langgraph_agent.py -v` 通过（不依赖外部 API key）

## Out of Scope

- 不改动 `structurizer.py`、`models.py`、`analyzer.py`、`threat_rule_engine.py`
- 不改动 Java 侧 `PythonAgentClient.java` 或其它后端代码
- 不改动 ES 索引挖掘 / 证据压缩 / 前端报告展示
- 不删除旧 `multi_agent.py` 和 `llm_agent.py`（保留作为回退参考）

## Technical Notes

### LangGraph v1.2 API

```python
from typing_extensions import TypedDict, Annotated
from langgraph.graph import StateGraph, START, END
from langgraph.graph.message import add_messages

class AgentState(TypedDict):
    events: str
    task_info: str
    threat_analysis: str
    risk_assessment: str
    final_report: str

builder = StateGraph(AgentState)
builder.add_node("threat_analyst", threat_analyst_node)
builder.add_node("risk_assessor", risk_assessor_node)
builder.add_node("report_writer", report_writer_node)
builder.add_edge(START, "threat_analyst")
builder.add_edge("threat_analyst", "risk_assessor")
builder.add_edge("risk_assessor", "report_writer")
builder.add_edge("report_writer", END)
graph = builder.compile()
result = graph.invoke(state)
```

### .env 规范

```env
# LLM configuration
LLM_API_KEY=sk-your-key-here
LLM_MODEL=deepseek-v4-flash
LLM_BASE_URL=https://api.deepseek.com/anthropic
```

### 关键文件

| 文件 | 角色 |
|------|------|
| `bigdata_sec/agent/run_agent.py` | CLI 入口，统一 `load_dotenv()`，调用新 LangGraph agent |
| `bigdata_sec/agent/langgraph_agent.py` | **新建** — LangGraph StateGraph 定义 + node 函数 |
| `bigdata_sec/agent/multi_agent.py` | 旧实现，不再导入（保留不删） |
| `bigdata_sec/agent/llm_agent.py` | 旧实现，不再导入（保留不删） |
| `bigdata_sec/.env` | **新建** — API 配置（gitignored） |
| `bigdata_sec/.env.example` | 更新变量名 |
| `setup.py` | 加 `langgraph` extras |
| `tests/test_langgraph_agent.py` | **新建** — mock 测试 |
