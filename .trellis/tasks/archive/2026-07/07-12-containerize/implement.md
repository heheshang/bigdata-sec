# Containerization — Implementation Plan

## Prerequisites

- Docker installed
- Maven 3.9+ (for `mvn package` when building API JAR locally)

## Implementation Order

### 1. Enable Spring Boot Layered JAR

**File**: `bigdata-sec-core/bigdata-sec-api/pom.xml`

Add `<layers><enabled>true</enabled></layers>` to spring-boot-maven-plugin configuration.

**Validate**: `mvn clean package -pl bigdata-sec-api -am` → check that `target/*.jar` contains `layers.idx`

---

### 2. API Dockerfile

**File**: `bigdata-sec-core/bigdata-sec-api/Dockerfile`

Multi-stage build:
- Stage 1: `maven:3.9-eclipse-temurin-17` → `mvn package -pl bigdata-sec-api -am`
- Stage 2: `eclipse-temurin:17-jre-alpine` → copy JAR layers

**Validate**: `docker build -t bigdata-sec-api -f bigdata-sec-core/bigdata-sec-api/Dockerfile bigdata-sec-core`

---

### 3. Spark Dockerfile

**File**: `bigdata-sec-spark/Dockerfile`

Base `bitnami/spark:3.5`, copy pre-built fat JAR.

**Note**: Requires `mvn package -pl bigdata-sec-spark -am` first.

**Validate**: `docker build -t bigdata-sec-spark -f bigdata-sec-spark/Dockerfile bigdata-sec-spark`

---

### 4. Python Dockerfile

**File**: `bigdata-sec-python/Dockerfile`

Base `python:3.11-slim`, `pip install -e .`, HEALTHCHECK.

**Validate**: `docker build -t bigdata-sec-python -f bigdata-sec-python/Dockerfile bigdata-sec-python`

---

### 5. .dockerignore Files

Create `.dockerignore` in:
- `bigdata-sec-core/bigdata-sec-api/`
- `bigdata-sec-spark/`
- `bigdata-sec-python/`

---

### 6. Update docker-compose.yml

**File**: `docker/docker-compose.yml`

- Add `api` service with build context + env vars
- Add `spark` and `python` services (optional/on-demand)
- Remove hardcoded passwords → `$` env var refs
- Wire `depends_on` with healthcheck conditions

**Validate**: `docker compose -f docker/docker-compose.yml config` (syntax check)

---

### 7. Update .env.example

Add new env vars for containerized services (api-specific vars).

---

### 8. Integration Smoke Test

```bash
docker compose -f docker/docker-compose.yml up -d postgres elasticsearch api
sleep 15
curl -f http://localhost:8080/api/v1/tasks
```

**Validate**: API returns 200.

---

## Rollback Points

- Step 1 (pom.xml change) — revert to original pom.xml
- Steps 2-4 (Dockerfiles) — `docker image rm` the tag
- Step 6 (compose) — `git checkout -- docker/docker-compose.yml`

## Validation Checklist

- [ ] `docker build` succeeds for all 3 images
- [ ] Image sizes within target (API < 500MB, Python < 300MB, Spark < 1.5GB)
- [ ] `docker compose config` no syntax errors
- [ ] `docker compose up -d` → all services healthy
- [ ] API endpoint returns valid response
- [ ] No hardcoded passwords in docker-compose.yml
