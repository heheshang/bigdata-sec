# Docker 部署与测试 — 执行计划

## 前置准备

1. 安装 Docker Compose 插件(Colima 环境):
   - `brew install docker-compose`(提供 `docker compose` 插件)
   - 验证: `docker compose version`
2. 创建 `.env`: `cp .env.example .env`(密钥可留空,ES 默认关闭 security)

## 构建与启动

3. 启动核心链路(首次会自动构建 api 镜像,Maven 多阶段构建耗时较长):
   - `docker compose -f docker/docker-compose.yml up -d postgres elasticsearch api`
4. 等待健康: `docker compose -f docker/docker-compose.yml ps` 观察三服务 healthy
   - api 依赖 postgres/es healthy 才会启动

## 部署验证

5. `curl -sf http://localhost:8080/actuator/health` → 期望 `{"status":"UP"}`
6. `curl -sf http://localhost:8080/api/v1/tasks` → 期望 2xx(对齐 CI E2E)
7. 初始化 ES 索引模板: `bash deploy/bin/init-es-templates.sh`
   - 验证模板: `curl -sf http://localhost:9200/_index_template/* | head`

## 容器内测试

8. 构建 Python 镜像: `docker build -t bigdata-sec-python:test -f bigdata-sec-python/Dockerfile bigdata-sec-python`
9. 容器内跑 pytest(跳过依赖 Spark/Docker 外部服务的用例):
   - `docker run --rm bigdata-sec-python:test python -m pytest tests/ -v -k "not spark and not docker" | tail -10`
   - 期望: 通过,无失败

## 收尾

10. 记录结果;如需保留环境则保留,否则 `docker compose -f docker/docker-compose.yml down`

## 风险与回退

- API 镜像构建失败 → 检查 Maven 依赖网络/代理;构建日志定位
- 端口冲突(5432/9200/8080)→ 检查本机占用
- 任何部署阻断问题 → 修复后重试,并在 PRD Notes 记录
