# 安全加固 — ES 认证 + 密码外置 + 密钥/依赖扫描

## Goal

消除项目中的安全风险：开启 ES 认证、移除硬编码密码、加入自动化安全扫描。

## Requirements

### ES 认证开启

- [ ] docker-compose.yml 中 ES 启用 `xpack.security.enabled=true`
- [ ] docker-compose.yml 设置 ES 初始密码（通过 `.env` 注入 `ELASTIC_PASSWORD`）
- [ ] API 服务配置 ES 用户名/密码连接（`.env` → `ES_USERNAME` / `ES_PASSWORD`）
- [ ] CI 中 ES 启用认证后 Java/Python 测试仍能通过
- [ ] ES setup init container（自动设置内置用户密码）

### 密码外置

- [ ] docker-compose.yml 移除所有硬编码密码（postgres, airflow/airflow, admin/admin）
- [ ] 所有密码/密钥统一通过 `.env` 注入
- [ ] `.env.example` 中 placeholder 改为显式标记（`<your-password>`）
- [ ] `.gitignore` 确认 `.env` 已忽略

### CI 安全扫描

- [ ] Gitleaks 扫描（push/PR 时检测密钥泄露）
- [ ] pip-audit / safety 扫描 Python 依赖漏洞
- [ ] `mvn dependency-check` 扫描 Java 依赖漏洞（可选，若配置不复杂）

## Acceptance Criteria

- [ ] ES 启动时认证开启，未认证请求返回 401
- [ ] API 使用认证后连接 ES，测试通过
- [ ] docker-compose 和 CI 配置中无明文密码
- [ ] Gitleaks + pip-audit CI 步骤通过（或已知漏洞已记录）

## Out of Scope

- TLS/SSL 证书配置（仅基本认证）
- Docker 镜像签名
- DAST/渗透测试
- 运行时安全（如 seccomp, AppArmor）

## Dependencies

- 依赖 containerize + ci-enhance 子任务部分完成（compose 就绪、CI 可扩展）
