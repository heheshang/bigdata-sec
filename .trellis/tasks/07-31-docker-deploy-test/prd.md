# Docker 部署与测试

## Goal

使用 Docker Compose 在本地(Colima)部署 bigdata-sec 核心链路(postgres + elasticsearch + api),并完成部署验证与容器内测试。

## Requirements

- 补齐 Docker Compose 工具链(`docker compose` 插件,当前缺失)
- 创建 `.env`(基于 `.env.example`,密钥留空或用户提供)
- 使用 `docker/docker-compose.yml` 启动核心链路服务:
  - postgres (16-alpine)
  - elasticsearch (8.11.0, 单节点)
  - api (Spring Boot 17, 多阶段构建)
- 启动顺序遵循 compose 的 healthcheck 依赖(api 依赖 postgres/es healthy)
- 初始化 ES 索引模板(`deploy/bin/init-es-templates.sh`)
- 测试:
  - API health: `GET /actuator/health`
  - 接口冒烟: `GET /api/v1/tasks`(对齐 CI E2E)
  - Python 镜像构建后,容器内运行 `pytest tests/ -v`(跳过 Spark/Docker 依赖的集成测试)
- 不启动 web/python/spark 常驻服务与监控栈(用户确认核心链路即可)

## Constraints

- 环境: macOS + Colima Docker daemon 已运行;`docker compose` 插件缺失
- API 镜像构建走多阶段 Maven 构建,耗时较长,需等待
- ES 8.11 默认关闭 xpack security(`ES_SECURITY_ENABLED=false`)
- 不修改现有 docker-compose.yml / Dockerfile(除非发现部署阻断问题)

## Acceptance Criteria

- [x] `docker compose version` 可正常执行(插件已安装)
- [x] `.env` 已创建并含默认配置
- [x] `docker compose -f docker/docker-compose.yml up -d postgres elasticsearch api` 全部 healthy
- [x] `curl http://localhost:8080/actuator/health` 返回 UP
- [x] `curl http://localhost:8080/api/v1/tasks` 返回 2xx(200)
- [x] ES 索引模板初始化脚本执行成功(19 个业务模板 + ILM 策略)
- [x] Python 镜像内 pytest 通过:287 passed(排除 spark/docker 依赖用例)
- [x] 部署阻断问题已修复:Dockerfile arm64 兼容、API logs 目录、langgraph 依赖

## Notes

### 部署中修复的阻断问题

1. **api Dockerfile**: `eclipse-temurin:17-jre-alpine` 无 arm64 镜像 → 换 `eclipse-temurin:17-jre-jammy`,apk → apt,adduser 语法改 Debian 风格
2. **api 启动失败**: logback 写 `./logs/` 无目录 → Dockerfile 创建 `/app/logs` 并授权 appuser
3. **python Dockerfile**: `adduser -S` 在 Debian slim 上歧义 → 改 `--system` 风格
4. **python 镜像缺测试依赖**: `langchain_openai`/`langgraph` 未安装 → `pip install -e ".[langgraph]"`
5. **测试运行方式**: 镜像无 `tests/` 和 `bigdata-sec-es/mappings`(测试用相对路径 `../../bigdata-sec-es`)→ 运行时报 `-v` 挂载宿主目录:`tests` 挂到 `/app/tests`,`bigdata-sec-es` 挂到 `/bigdata-sec-es`

### 环境说明

- 本机 Colima + Docker 29.7.0;`docker compose` 插件经 brew 安装后需 symlink 到 `~/.docker/cli-plugins/docker-compose`
- 会话开始前已存在未提交改动(docker-compose.yml 等),与本任务无关
- 运行中的容器:bigdata-sec-postgres / bigdata-sec-es / bigdata-sec-api(均 healthy)
