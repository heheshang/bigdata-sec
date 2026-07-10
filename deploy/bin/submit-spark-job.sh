#!/bin/bash
set -euo pipefail

# submit-spark-job.sh — Submit LogMiningJob to YARN
# Usage: ./submit-spark-job.sh <taskId> <indexType> <basePath>

if [ $# -lt 3 ]; then
    echo "Usage: $0 <taskId> <indexType> <basePath>"
    echo "Example: $0 1 host hdfs://namenode:8020/data/sec"
    exit 1
fi

TASK_ID=$1
INDEX_TYPE=$2
BASE_PATH=$3

JAR="bigdata-sec-spark-assembly-1.0.0.jar"

if [ ! -f "$JAR" ]; then
    echo "Error: $JAR not found. Build with: sbt assembly"
    exit 1
fi

spark-submit \
    --master yarn \
    --deploy-mode cluster \
    --class com.bigdata.sec.spark.jobs.LogMiningJob \
    --num-executors 8 \
    --executor-cores 4 \
    --executor-memory 8g \
    --conf spark.sql.adaptive.enabled=true \
    --conf spark.sql.adaptive.skewJoin.enabled=true \
    --conf spark.sql.adaptive.coalescePartitions.enabled=true \
    --conf spark.dynamicAllocation.enabled=false \
    --conf spark.driver.extraJavaOptions="--add-exports java.base/sun.nio.ch=ALL-UNNAMED --add-opens java.base/sun.nio.ch=ALL-UNNAMED" \
    --conf spark.executor.extraJavaOptions="--add-exports java.base/sun.nio.ch=ALL-UNNAMED --add-opens java.base/sun.nio.ch=ALL-UNNAMED" \
    "$JAR" \
    --taskId "$TASK_ID" \
    --indexType "$INDEX_TYPE" \
    --basePath "$BASE_PATH"
