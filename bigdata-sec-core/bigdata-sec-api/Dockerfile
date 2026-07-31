FROM maven:3.9-eclipse-temurin-17 AS builder
WORKDIR /build
COPY bigdata-sec-core/pom.xml bigdata-sec-core/
COPY bigdata-sec-core/bigdata-sec-api/pom.xml bigdata-sec-core/bigdata-sec-api/
COPY bigdata-sec-core/bigdata-sec-common/pom.xml bigdata-sec-core/bigdata-sec-common/
COPY bigdata-sec-core/bigdata-sec-dal/pom.xml bigdata-sec-core/bigdata-sec-dal/
COPY bigdata-sec-core/bigdata-sec-service/pom.xml bigdata-sec-core/bigdata-sec-service/
COPY pom.xml .
RUN mvn dependency:go-offline -pl bigdata-sec-core/bigdata-sec-api -am --no-transfer-progress || true
COPY . .
RUN mvn clean package -pl bigdata-sec-core/bigdata-sec-api -am --no-transfer-progress -DskipTests
RUN java -Djarmode=layertools -jar bigdata-sec-core/bigdata-sec-api/target/*.jar extract --destination /extracted

FROM eclipse-temurin:17-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl && \
    rm -rf /var/lib/apt/lists/* && \
    addgroup --system appgroup && adduser --system --ingroup appgroup appuser
WORKDIR /app
COPY --from=builder /extracted/dependencies/ ./
COPY --from=builder /extracted/spring-boot-loader/ ./
COPY --from=builder /extracted/snapshot-dependencies/ ./
COPY --from=builder /extracted/application/ ./
RUN mkdir -p /app/logs && chown -R appuser:appgroup /app
USER appuser
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD curl -f http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
