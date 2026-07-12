# 容器化 — Dockerfile + docker-compose

## Goal

为三个应用模块编写 Dockerfile，并集成到 docker-compose 中，实现一键启动完整应用栈。

## Requirements

### Dockerfile

- [ ] `bigdata-sec-api/Dockerfile` — 多阶段构建，Spring Boot layered JAR
  - Build 阶段：maven:3.9-eclipse-temurin-17 → `mvn clean package -pl bigdata-sec-api -am`
  - Runtime 阶段：eclipse-temurin:17-jre-alpine
  - 启用 Spring Boot layered JAR（`spring-boot-maven-plugin` 配置层提取）
  - Expose port 8080
  - HEALTHCHECK

- [ ] `bigdata-sec-spark/Dockerfile` — Spark 3.5 + 应用 JAR
  - Base: bitnami/spark:3.5
  - 复制 fat JAR 到 `/opt/bitnami/spark/app/`
  - 默认 entrypoint 为 `spark-submit --master local[*]`
  - 支持 `SPARK_MASTER` 环境变量覆盖

- [ ] `bigdata-sec-python/Dockerfile` — Python AI 研判服务
  - Base: python:3.11-slim
  - pip install `-e bigdata-sec-python`
  - 默认运行 pytest（后续可改为 gunicorn/uvicorn API 服务）
  - HEALTHCHECK

### .dockerignore

- [ ] `.dockerignore` 各模块根目录（排除 .venv/ target/ .git/ .idea/ __pycache__/ .pytest_cache/）

### docker-compose

- [ ] 现有 `docker/docker-compose.yml` 集成 API / Spark / Python 服务
- [ ] 密码外置到 `.env`（移除 hardcode）
- [ ] API 服务依赖 postgres + elasticsearch（`depends_on` + `condition: service_healthy`）
- [ ] API 服务配置环境变量注入（DB / ES / Claude API 等）
- [ ] Python 服务（可选：作为独立模块启动，运行测试或监听模式）
- [ ] Spark 服务（local 模式，可按需 `docker compose run spark`）

### 验证

- [ ] `docker build` 三个镜像均通过
- [ ] `docker compose up -d` 所有服务健康
- [ ] API 端点在容器内可达（`curl localhost:8080/api/v1/tasks`）

## Acceptance Criteria

- [ ] API 镜像 < 500MB（JRE + 应用层）
- [ ] Python 镜像 < 300MB
- [ ] Spark 镜像 < 1.5GB（基础镜像 + JAR）
- [ ] `docker compose up -d postgres elasticsearch api` 一键启动
- [ ] docker-compose 中无硬编码密码

## Out of Scope

- CI 中构建和推送镜像（属于 ci-enhance 任务）
- 镜像安全扫描（属于 ci-enhance / security-harden）
- Kubernetes 清单
