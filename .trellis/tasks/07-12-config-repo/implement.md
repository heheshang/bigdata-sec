## Implementation Checklist

1. 创建 `TaskConfigRepository.java`（task_config 表操作）
2. 创建 `AnalysisReportRepository.java`（analysis_report 表操作）
3. 创建 `AnalysisFeedbackRepository.java`（analysis_feedback 表操作）
4. 修改 `TaskConfigService.java`：注入三个 Repository，移除 JdbcTemplate
5. 编译验证

## Validation

```bash
cd bigdata-sec-core && mvn compile -pl bigdata-sec-service -am
```
