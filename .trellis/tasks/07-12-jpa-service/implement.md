## Checklist

1. ADD spring-boot-starter-data-jpa to bigdata-sec-service/pom.xml
2. Create entity/TaskConfigEntity.java
3. Create entity/TaskExecutionEntity.java
4. Create entity/AnalysisReportEntity.java
5. Create entity/AnalysisFeedbackEntity.java
6. Create entity/TaskIdempotencyEntity.java
7. Create jpa/TaskConfigJpaRepository.java
8. Create jpa/TaskExecutionJpaRepository.java
9. Create jpa/AnalysisReportJpaRepository.java
10. Create jpa/AnalysisFeedbackJpaRepository.java
11. Create jpa/IdempotencyJpaRepository.java
12. Migrate TaskConfigService → JPA
13. Migrate TaskOrchestrator → JPA
14. Migrate TaskTimeoutWatcher → JPA
15. Migrate IdempotencyInterceptor → JPA
16. Migrate TaskController → JPA
17. Compile verify

## Validation

```bash
cd bigdata-sec-core && mvn compile -q
```
