# 核心代码添加中文注释

## 目标

为项目核心 Java 代码添加中文注释，提升代码可读性和可维护性。

## 范围

### 涵盖（10 个 Tier 1 核心文件）
| 文件 | 说明 |
|------|------|
| TaskOrchestrator.java | 核心任务编排引擎 |
| TaskConfigService.java | 任务状态机 + 报告持久化 |
| DeltaMiningExecutor.java | ES 增量挖掘引擎 |
| TaskState.java | 9 状态状态机 |
| TaskTimeoutWatcher.java | 超时监控 |
| AgentBundleService.java | HDFS Bundle 处理 |
| PythonAgentClient.java | Python 子进程调用 |
| CallbackController.java | Airflow 回调 |
| EvidenceFieldFilter.java | 字段过滤 + 去重 |
| EvidenceBundleCompressor.java | 证据压缩 |

### 不涵盖
- JPA Repository 接口
- Entity/DTO 类
- SecApplication 启动类
- Spark/Python 模块

## 注释风格
- 类级：中文说明类职责
- 方法级：中文说明逻辑目的
- 关键代码段：中文说明设计意图
- 不添加逐行琐碎注释

## Acceptance Criteria
1. 10 个核心文件均添加了中文注释
2. 编译通过
3. 注释简洁，不干扰代码阅读
