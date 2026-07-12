# 更新 README 和架构文档

## 目标

全面审查项目文档，排除过时内容，更新 README.md 和 Obsidian 面试架构分析文档以反映最新代码状态。

## 确认事实

### 项目结构
- Java 后端在 `bigdata-sec-core/` 子目录下（非根目录）
- 19 个 ES 索引模板（含 sec-dlp-*，不含 sec-ids-*）
- ES 客户端从手动 EsClientConfig 迁移为 Spring Boot auto-config
- 状态机新增 DRILL_DOWN 状态
- JDBC 操作已迁移到 @Repository 类（部分→JPA）
- Python 测试: 308 passed, 6 skipped

### 过时文档（排除）
- `docs/ARCHITECTURE.md`（1174行）— 根目录 ARCHITECTURE.md（210行）的旧版详细副本，内容重复需排除
- `docs/plans/2026-07-09-soc-platform-implementation.md`（1807行）— 旧的实现计划，所有阶段已完成

### 需保留的文档
- `ARCHITECTURE.md`（根目录）— 已更新（EsClientConfig→ElasticsearchClient auto-config）
- `docs/DATA_FLOW.md` — 详尽的数据流文档，仍准确
- `docs/test-full-link.md` — 测试策略文档，仍准确
- `diagrams/` — 架构图，部分需更新

## Requirements

1. 更新根目录 `README.md`
2. 更新 Obsidian Vault 面试文档
3. 排除无用文档（docs/ARCHITECTURE.md、docs/plans/）
4. 更新 `diagrams/architecture-overview.mmd` 中过时内容

## Acceptance Criteria

1. README.md 反映 19 个索引、ES auto-config、DRILL_DOWN 状态、正确 Maven 路径
2. Obsidian 文档修正索引数（18→19）、删除不存在的 sec-ids-*、更新状态机
3. 无用文档从 README 引用中移除
4. diagrams/architecture-overview.mmd 同步更新

## Out of Scope

- 不修改 Python/Airflow/Spark 相关文档的内部细节
- 不重写 docs/DATA_FLOW.md 或 docs/test-full-link.md
- 不删除物理文件，仅从 README 引用中排除

## Open Questions

（无）
