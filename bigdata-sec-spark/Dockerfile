FROM maven:3.9-eclipse-temurin-17 AS builder
WORKDIR /build
COPY pom.xml .
COPY bigdata-sec-spark/pom.xml bigdata-sec-spark/
COPY bigdata-sec-spark/src bigdata-sec-spark/src
RUN mvn clean package -pl bigdata-sec-spark -am -DskipTests --no-transfer-progress

FROM bitnami/spark:3.5
USER root
RUN mkdir -p /opt/bitnami/spark/app
COPY --from=builder /build/bigdata-sec-spark/target/bigdata-sec-spark-*.jar /opt/bitnami/spark/app/app.jar
RUN chmod 644 /opt/bitnami/spark/app/app.jar
USER 1001
ENV SPARK_MASTER=local[*]
ENTRYPOINT exec spark-submit --master "${SPARK_MASTER}" --class "com.bigdata.sec.spark.jobs.LogMiningJob" /opt/bitnami/spark/app/app.jar
