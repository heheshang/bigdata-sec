# PRD: ES Spring Data + 自动配置

## Goal

添加 spring-boot-starter-data-elasticsearch，用自动配置替代手动 EsClientConfig，创建 @Document 类。

## Files

- `bigdata-sec-common/pom.xml` — add spring-boot-starter-data-elasticsearch
- `EsClientConfig.java` — REMOVE (auto-config replaces it)
- Create `entity/SecEventDocument.java` — @Document class
- `DeltaMiningExecutor.java` — use auto-configured ElasticsearchClient

## Out of Scope

- 迁移 PIT/search_after 到 Repository 抽象（保持原生客户端）

## Acceptance Criteria

- [ ] spring-boot-starter-data-elasticsearch 依赖添加
- [ ] EsClientConfig 移除，应用启动使用自动配置
- [ ] @Document 类创建
- [ ] 编译通过
