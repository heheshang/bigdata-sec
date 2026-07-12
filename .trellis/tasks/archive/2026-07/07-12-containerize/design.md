# Containerization — Design

## Architecture

### Dockerfile Placement

```
bigdata-sec/
├── bigdata-sec-core/
│   └── bigdata-sec-api/
│       └── Dockerfile          # Spring Boot layered JAR
├── bigdata-sec-spark/
│   └── Dockerfile              # bitnami/spark + fat JAR
├── bigdata-sec-python/
│   └── Dockerfile              # python:3.11-slim + pip install
├── docker/
│   └── docker-compose.yml      # All services combined
└── .env                        # Passwords, API keys (gitignored)
```

### API Dockerfile — Multi-stage Build

```
Stage 1 (builder): maven:3.9-eclipse-temurin-17
  → mvn clean package -pl bigdata-sec-api -am
  → Extracts layered JAR (dependencies, spring-boot-loader, snapshot-dependencies, application)

Stage 2 (runtime): eclipse-temurin:17-jre-alpine
  → Copies layers in order (maximize cache reuse)
  → Entrypoint: java -jar app.jar
```

**Key**: Enable layered JAR in `bigdata-sec-api/pom.xml`:
```xml
<plugin>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-maven-plugin</artifactId>
  <configuration>
    <layers>
      <enabled>true</enabled>
    </layers>
  </configuration>
</plugin>
```

### Spark Dockerfile

```
Base: bitnami/spark:3.5
  → Creates /opt/bitnami/spark/app/ directory
  → Copies fat JAR
  → ENV SPARK_MASTER=local[*] (overridable)
  → ENTRYPOINT: spark-submit --master $SPARK_MASTER ...
```

Requires Maven to build the Spark fat JAR first (shade plugin). For CI, this happens in a separate Maven job; the Dockerfile expects a pre-built JAR.

### Python Dockerfile

```
Base: python:3.11-slim
  → WORKDIR /app
  → COPY bigdata-sec-python/ ./
  → RUN pip install --no-cache-dir -e .
  → HEALTHCHECK: python -c "import bigdata_sec" (module importable)
  → CMD: python -m pytest tests/ -v (dev/test mode)
```

## Service Topology

```
┌─────────────────────────────────────────────────┐
│ docker-compose.yml                               │
│                                                   │
│  postgres ─── elasticsearch ──── prometheus      │
│     │              │                │             │
│     ├──────────────┤                │             │
│     │              │                │             │
│  api ◄─────────────┤           grafana            │
│     │                                             │
│  python (optional, test mode)                     │
│                                                   │
│  spark (on-demand: docker compose run spark)       │
└─────────────────────────────────────────────────┘
```

### Dependency Chain
```
api:
  depends_on:
    postgres: condition: service_healthy
    elasticsearch: condition: service_healthy
```

## Environment Variables

API service needs in docker-compose:

```
POSTGRES_URL=jdbc:postgresql://postgres:5432/bigdata_sec
POSTGRES_USER=${POSTGRES_USER}
POSTGRES_PASSWORD=${POSTGRES_PASSWORD}
ES_HOSTS=http://elasticsearch:9200
ES_USERNAME=${ES_USERNAME}
ES_PASSWORD=${ES_PASSWORD}
CLAUDE_API_KEY=${CLAUDE_API_KEY}
```

All secrets sourced from `.env` (not committed).

## .dockerignore Patterns

```
**/target/
**/.venv/
**/__pycache__/
**/*.pyc
**/.pytest_cache/
**/.git/
**/.idea/
**/*.iml
**/node_modules/
```

## Build Commands

```bash
# API
docker build -t bigdata-sec-api -f bigdata-sec-core/bigdata-sec-api/Dockerfile .

# Spark
docker build -t bigdata-sec-spark -f bigdata-sec-spark/Dockerfile .

# Python
docker build -t bigdata-sec-python -f bigdata-sec-python/Dockerfile .
```

## Trade-offs

| Decision | Why | Alternative |
|----------|-----|-------------|
| API Dockerfile 放在模块目录 | 构建上下文最小、layer cache 好 | 放根目录（构建上下文大） |
| Spark 不内嵌 Maven build | 分离构建和打包，CI 中更灵活 | 单阶段 Dockerfile 耦合 build |
| Python 用 slim 而非 alpine | pip wheels 兼容性好 | alpine 更小但有编译问题 |
