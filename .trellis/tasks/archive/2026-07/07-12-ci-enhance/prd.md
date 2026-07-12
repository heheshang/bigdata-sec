# CI 增强 — 镜像构建 + 集成测试 + 安全扫描

## Goal

在现有 CI（Java compile+test, Python lint+test）基础上添加 Docker 镜像构建、集成测试、安全扫描步骤。

## Requirements

### Docker 镜像构建

- [ ] CI 中添加 Docker 镜像构建步骤（build only，暂不推送 registry）
- [ ] 构建三个镜像：bigdata-sec-api / bigdata-sec-spark / bigdata-sec-python
- [ ] 利用 GitHub Actions cache 加速 Maven 依赖和 Docker layer cache

### 集成测试增强

- [ ] E2E smoke 从 placeholder 替换为真实测试：
  - `docker compose up -d postgres elasticsearch api`
  - 等待服务健康
  - `curl -f` API 端点验证
- [ ] 使用 `docker compose run --rm python pytest ...` 运行 Python 集成测试

### 触发策略

- [ ] push/PR main（已有）
- [ ] 可选：tags 触发完整构建

### 安全扫描（配合 security-harden 子任务）

- [ ] CI 中添加 Trivy 镜像扫描（CRITICAL/HIGH 级别告警）
- [ ] CI 中添加 Gitleaks 密钥扫描
- [ ] CI 中添加 pip-audit Python 依赖安全扫描

## Acceptance Criteria

- [ ] PR CI 通过后自动构建三个镜像
- [ ] E2E smoke 真实验证 API + PG + ES 连通
- [ ] Trivy 扫描无 CRITICAL 漏洞（记录 HIGH）
- [ ] Gitleaks 扫描通过
- [ ] pip-audit 无已知漏洞

## Out of Scope

- 镜像推送至远程 Registry（后续阶段）
- CD 部署流水线
- Kubernetes CI 集成

## Dependencies

- 依赖 containerize 子任务完成（Dockerfile + compose 就绪）
