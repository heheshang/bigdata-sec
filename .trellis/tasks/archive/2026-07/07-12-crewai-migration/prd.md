# crewAI 重构 Python AI 功能

## Goal

将现有 Python AI 分析（`bigdata_sec/agent/`）从单次 Anthropic Claude LLM 调用 + 规则回退重构为 crewAI 多智能体编排，LLM 切换为 DeepSeek Flash。保留与 Java 后端的进程调用契约不变。

## Background

当前架构：
- 入口 `run_agent.py --input <json>`，由 Java `PythonAgentClient` 通过 `ProcessBuilder` 调用
- 输入 JSON：`task_id`, `index_type`, `events[]`, `total_events`
- 输出 JSON：`THREAT_SUMMARY`, `ATTACK_CHAIN`, `RISK_ASSESSMENT`, `AFFECTED_ASSETS`, `RECOMMENDATIONS`
- 处理流程：`Structurizer.structurize()` → `LLMAgent.analyze_threats()` → 无 API Key 时回退 `run_rule_analysis()`
- LLM 当前使用 Anthropic Claude（`anthropic` SDK），需 `ANTHROPIC_API_KEY` 环境变量
- 规则引擎 `threat_rule_engine.py` 有 6 条内置规则（T001-T006）

决策：采用 **3-Agent 时序编排（方案 B）**，而不是 2-agent（失去 crewAI 价值）或 4-agent（过度）。

## Requirements

| ID | 需求 | 验收 |
|----|------|------|
| R1 | 新建 `bigdata_sec/agent/crew_agent.py`，定义 3 个 Agent（ThreatAnalyst / RiskAssessor / ReportWriter），时序执行 | AC1 |
| R2 | 切换 LLM 为 DeepSeek Flash，通过 `langchain_openai.ChatOpenAI` 适配（key `sk-915acdc627564fa69a409ada729e9abe`, model `deep-seek-flash`, base URL `https://api.deepseek.com/anthropic`） | AC2 |
| R3 | 保留规则回退：crewAI / DeepSeek 不可用时 fallback 到 `run_rule_analysis()`，输出含 `fallback: true` | AC3 |
| R4 | 入口保持 `run_agent.py --input <json>`，不改变 Java `PythonAgentClient` 调用方式 | AC1 |
| R5 | 将 `crewai` + `langchain-community` + `langchain-openai` 加入 `setup.py` extras | AC4 |
| R6 | 错误处理：catch 所有 crew 编排异常 → fallback + logger.warning | AC3 |
| R7 | 更新测试：新增 `test_crew_agent.py`，保持现有 `AnalysisResultChecker` 测试不变 | AC5 |

## Acceptance Criteria

- [ ] AC1: `run_agent.py --input '<json>'` 调用后，crewAI Crew 完成分析并输出标准 5 字段 JSON 到 stdout
- [ ] AC2: DeepSeek Flash API 正常工作（返回非 `fallback` 标记的分析）
- [ ] AC3: `DEEPSEEK_API_KEY` 未设置或 API 调用失败时，自动回退到规则引擎（输出含 `fallback: true`）
- [ ] AC4: `pip install -e .[crewai]` 可安装所有依赖
- [ ] AC5: `pytest tests/test_crew_agent.py -v` 通过（不依赖外部 API key）

## Out of Scope

- 不改动 `structurizer.py`、`models.py`、`analyzer.py`、`threat_rule_engine.py`
- 不改动 Java 侧 `PythonAgentClient.java` 或其它后端代码
- 不改动 ES 索引挖掘 / 证据压缩 / 前端报告展示
- 不删除旧 `llm_agent.py`（保留作为回退参考，不再导入）

## Technical Notes

### 关键文件

| 文件 | 角色 |
|------|------|
| `bigdata_sec/agent/run_agent.py:110-147` | CLI 入口，被 Java 调用 |
| `bigdata_sec/agent/crew_agent.py` | **新建** — 定义 Agents, Tasks, Crew 及 `run_crew_analysis()` |
| `bigdata_sec/agent/llm_agent.py` | 旧实现，不再导入（保留不删） |
| `bigdata_sec/agent/models.py:5-33` | SecurityEvent, StructuredInput 等数据类 |
| `bigdata_sec/agent/structurizer.py:11-65` | ES 事件去重/排序/截断 |
| `bigdata_sec/agent/analyzer.py:7-17` | AnalysisResultChecker — 判断是否需人工审核 |
| `bigdata_sec/rules/threat_rule_engine.py:3-211` | 6 条内置规则，作为 fallback |
| `setup.py:1-11` | 包配置，需加 crewai extras |
| `tests/test_llm_agent.py:7-72` | 现有测试（LLMAgent 部分需迁移） |

### 3-Agent 时序编排

```
Agent 1: ThreatAnalyst (Senior SOC Security Analyst)
  Task: 分析事件 → 输出 THREAT_SUMMARY + ATTACK_CHAIN
Agent 2: RiskAssessor (Security Risk Architect)
  Task: 评估风险 → 输出 RISK_ASSESSMENT + AFFECTED_ASSETS
Agent 3: ReportWriter (Security Report Editor)
  Task: 合并结果 → 输出完整 5 字段 JSON
```

### LLM 配置

```python
from langchain_openai import ChatOpenAI

llm = ChatOpenAI(
    model="deep-seek-flash",
    api_key=os.environ.get("DEEPSEEK_API_KEY"),
    base_url="https://api.deepseek.com/anthropic",
)
```

## 已做决策

| 决策 | 选择 | 理由 |
|------|------|------|
| Agent 数量 | 3 | 与 5 个输出字段自然对齐，避免 2-agent 过浅、4-agent 过重 |
| 编排方式 | sequential | 时序处理，下游 agent 依赖上游输出 |
| Tool use | 无 | 纯 LLM 推理即可满足 SOC 分析需求 |
| 入口点 | 不变（run_agent.py） | Java 侧无改造成本 |
| 旧文件 | 保留不删 | 需要时参考 rollback |
