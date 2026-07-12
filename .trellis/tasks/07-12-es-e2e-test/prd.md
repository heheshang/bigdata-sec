# ES 日志全链路测试

## Goal

向 ES 注入 19 种安全索引的全量测试数据，运行 Python AI 分析链，验证全链路正常产出报告。

## Requirements

1. 生成所有 19 种索引模板的模拟数据，每种 1000 条
2. 通过 `generate_sample_data.py` 批量写入本地 ES
3. 通过 `run_agent.py` 调用 Structurizer → LangGraph Agent → ReportGenerator 产出报告
4. 验证输出报告格式正确，包含跨索引关联证据链

## Acceptance Criteria

- [ ] 19 种 ES 索引均写入 ≥ 1000 条文档
- [ ] ES 索引模板/ILM/别名正确应用
- [ ] Python full chain (structurizer → langgraph → report) 正常产出 markdown
- [ ] 报告包含跨索引关联链

## Out of Scope

- Java API 层验证（纯 Python 链路）
- Spark 模块集成测试
- Airflow DAG 触发
