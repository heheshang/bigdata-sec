# 多智能体分析 — 设计文档

## Architecture

```
Java PythonAgentClient
  │  python3 run_agent.py --input <json>
  ▼
run_agent.py  (入口，不变)
  │
  ├─ build_structured_input(raw)  [Structurizer, 不变]
  │
  ├─ run_multi_agent_analysis(structured_input)     ← 新增
  │   ├─ 获取 DEEPSEEK_API_KEY
  │   ├─ MultiAgentAnalyzer(api_key)
  │   │   ├─ Agent 1: Threat Analyst  (anthropic SDK → DeepSeek)
  │   │   ├─ Agent 2: Risk Assessor   (anthropic SDK → DeepSeek, 接过 Agent 1 输出)
  │   │   └─ Agent 3: Report Writer   (anthropic SDK → DeepSeek, 输出 5 字段 JSON)
  │   └─ return final JSON
  │
  ├─ 成功 → print(json.dumps(analysis))
  │
  └─ 分析含 fallback → run_rule_analysis() → print()
```

## 与旧方案对比

| 项目 | 旧 (LLMAgent) | 新 (MultiAgentAnalyzer) |
|------|--------------|------------------------|
| LLM 调用 | 1 次 Claude API | 3 次 DeepSeek API（时序） |
| SDK | `anthropic.Anthropic` | `anthropic.Anthropic`（base_url 指向 DeepSeek） |
| 模型 | claude-sonnet-4 | deep-seek-flash |
| API Key | ANTHROPIC_API_KEY | DEEPSEEK_API_KEY → 回退到代码内 key |
| 多智能体 | 无 | 3 agent 时序，每 agent 角色不同 |
| Base URL | 默认 | `https://api.deepseek.com/anthropic` |

## Data Flow

```
Crew.kickoff(inputs={"events_str": ..., "task_info": ..., "total_events": ...})
  │
  ├─ Agent 1: Threat Analyst
  │   ├─ system: "You are a Senior SOC Security Analyst..."
  │   ├─ user: task_info + events_str → "Provide THREAT_SUMMARY + ATTACK_CHAIN"
  │   └─ output: text with THREAT_SUMMARY + ATTACK_CHAIN sections
  │
  ├─ Agent 2: Risk Assessor
  │   ├─ system: "You are a Security Risk Architect..."
  │   ├─ user: task_info + events_str + Agent1 output → "Provide RISK_ASSESSMENT + AFFECTED_ASSETS"
  │   └─ output: text with RISK_ASSESSMENT + AFFECTED_ASSETS sections
  │
  └─ Agent 3: Report Writer
      ├─ system: "You are a Security Report Editor... Output ONLY valid JSON"
      ├─ user: task_info + Agent1 output + Agent2 output → "Combine into 5-field JSON"
      └─ output: JSON string (parsed by _parse_json)
```

## Output Contract（不变）

```
{
  "THREAT_SUMMARY": "...",
  "ATTACK_CHAIN": "...",
  "RISK_ASSESSMENT": "...",
  "AFFECTED_ASSETS": "...",
  "RECOMMENDATIONS": "...",
  "requires_manual_review": false   // 由 AnalysisResultChecker 追加
}
```

Fallback 输出含 `"fallback": true`。

## Files

### New: `bigdata_sec/agent/multi_agent.py`

- `_format_events()` / `_format_task_info()` — 格式化事件为 prompt 文本
- `_parse_sections()` — 从 LLM 输出中提取 `SECTION: content` 格式段落
- `MultiAgentAnalyzer` 类
  - `__init__(api_key)` — 创建 `anthropic.Anthropic` client，base_url 指向 DeepSeek
  - `_call(system, messages)` — 调用 Anthropic Messages API，含 3 次重试
  - `analyze(structured_input)` — 时序执行 3 个 agent
  - `_parse_json(text)` — 从 Agent 3 输出解析 JSON（直接解析 / code fence / regex）

### Modified: `bigdata_sec/agent/run_agent.py`

- 引入 `MultiAgentAnalyzer` 替代 `LLMAgent`
- `run_llm_analysis()` → `run_multi_agent_analysis()`
- API key 优先级：`DEEPSEEK_API_KEY` > `ANTHROPIC_API_KEY` > 硬编码 key

## Error Handling

```
MultiAgentAnalyzer.analyze()
  ├─ Agent 1 调用失败（3 次重试后）→ return {"fallback": true}
  ├─ Agent 2 调用失败 → return {"fallback": true}
  ├─ Agent 3 调用失败 → return {"fallback": true}
  └─ JSON 解析失败 → 回退 section parser → 仍失败 → return {"fallback": true}

run_agent.py main():
  └─ 上述返回 fallback → run_rule_analysis()
```

## Dependencies

- `anthropic>=0.30.0`（已存在于 setup.py `install_requires`，无需新增）

不再需要 `crewai` / `langchain-community` / `langchain-openai`。

## Rollback

- 恢复 `run_agent.py` 中 `run_llm_analysis()` 调用和 `from .llm_agent import LLMAgent`
- 删除 `multi_agent.py`
- 旧 `llm_agent.py` 未修改可随时切回
