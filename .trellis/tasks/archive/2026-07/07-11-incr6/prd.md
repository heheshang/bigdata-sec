# Incr6 - CI-CD-容器化-安全加固

## Goal

在现有基础 CI 之上，建立完整的 CI/CD 流水线、应用容器化、以及平台安全加固，提升交付效率和安全性。

## Background / Confirmed Facts

### 现有 CI (ci.yml, Incr1)
- Java compile + test (Maven)
- Python lint (flake8) + test (pytest)
- E2E smoke test 为占位（跳过）
- 仅触发 main 分支 push/PR

### 现有容器化
- 无各模块 Dockerfile（bigdata-sec-api / bigdata-sec-spark / bigdata-sec-python）
- docker-compose.yml 仅含基础设施：PostgreSQL、ES、Prometheus、Grafana
- docker-compose.airflow.yml 仅 Airflow
- 无容器镜像构建/推送/仓库集成

### 现有安全状况
- ES `xpack.security.enabled=false`，认证关闭
- docker-compose 中硬编码密码（postgres、airflow/airflow）
- .env.example 含 placeholder（changeme）
- 无密钥扫描、镜像漏洞扫描、SAST

## Scope Decision

三个方向都做，分层次推进：**容器化优先 → CI 增强次之 → 安全加固穿插**

## Requirements

### Phase 1: 容器化

- [ ] bigdata-sec-api Dockerfile（多阶段构建，Spring Boot layered JAR）
- [ ] bigdata-sec-spark Dockerfile（Spark 3.5 基础镜像 + 应用 JAR）
- [ ] bigdata-sec-python Dockerfile（轻量 base image + pip install）
- [ ] docker-compose.yml 集成应用服务（api / spark / python），与基础设施组合
- [ ] .dockerignore 各模块（排除 venv / target / .git 等）

### Phase 2: CI 增强

- [ ] CI 中添加 Docker 镜像构建步骤（build only，暂不推送）
- [ ] CI 中添加镜像安全扫描（trivy）
- [ ] CI E2E smoke 替换为 docker-compose 真实集成测试
- [ ] 完善触发策略（除 main 外 tags / release）

### Phase 3: 安全加固

- [ ] ES 启用 xpack.security + 证书配置
- [ ] 密码外置：docker-compose 移除硬编码密码，统一通过 .env 注入
- [ ] CI 中添加 Gitleaks / truffleHog 密钥扫描
- [ ] CI 中添加 dependency-check / pip-audit 依赖安全扫描

## Acceptance Criteria

- [ ] 各模块 Dockerfile 构建通过，镜像 < 500MB（Java）/ < 300MB（Python）
- [ ] docker-compose up 能一键启动完整应用栈
- [ ] CI 中所有安全扫描步骤通过
- [ ] ES 认证开启后 CI 测试通过
- [ ] 无硬编码密码残留

## Out of Scope

- CD 部署流水线（推送到生产环境） — 留到后续
- Kubernetes 清单
- 容器镜像推送至远程 Registry
- DAST / 渗透测试

## Notes

- Complex task: will need `design.md` + `implement.md`
- 镜像大小目标仅供参考，具体根据实际优化
