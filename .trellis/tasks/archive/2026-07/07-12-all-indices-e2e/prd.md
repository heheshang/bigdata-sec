# 剩余 18 种索引全链路测试

## Goal
对除 firewall 外的 18 种索引类型，分别通过 Java API 创建任务 → 触发执行 → 验证 LLM 分析报告

## Scope
- host, network, app, audit, auth, dns, proxy, process, file, registry, cloud, container, kubernetes, threat, alert, vulnerability, email, dlp
- 每种单独创建 task_config → task_execution
- 验证 status=SUCCESS or PENDING_MANUAL_REVIEW
- 验证 analysis_report 包含非 mock 的 LLM 分析内容

## Acceptance Criteria
- [ ] 18/18 创建成功
- [ ] 18/18 完成非 mock 的 LLM 分析
- [ ] 18/18 报告中至少包含 THREAT_SUMMARY / RISK_ASSESSMENT 等关键字段
