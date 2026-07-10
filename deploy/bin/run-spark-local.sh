#!/bin/bash
set -euo pipefail

# run-spark-local.sh — Run Spark job locally with Java 17/21
# Usage: ./run-spark-local.sh --taskId <id> --indexType <type> --basePath <path>

MAIN_CLASS="com.bigdata.sec.spark.jobs.LogMiningJob"

# Force local mode (dev only)
ARGS=()
HAS_MASTER=0
for arg in "$@"; do
  ARGS+=("$arg")
  if [ "$arg" = "--master" ]; then HAS_MASTER=1; fi
done
if [ "$HAS_MASTER" -eq 0 ]; then
  ARGS+=(--master local[1])
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="${SCRIPT_DIR}/../.."

# Build classpath from Maven (runtime needed for parquet-jackson shading)
mvn -f "$PROJECT_DIR/pom.xml" dependency:build-classpath \
  -pl bigdata-sec-spark \
  -DincludeScope=runtime \
  -Dmdep.outputFile=/tmp/spark-cp.txt \
  -q 2>/dev/null

CLASSPATH="$(cat /tmp/spark-cp.txt):${PROJECT_DIR}/bigdata-sec-spark/target/classes"

# Use JAVA 17+ (not 25 — Spark 3.5 doesn't support it)
JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 17 2>/dev/null || /usr/libexec/java_home -v 21 2>/dev/null || echo '/usr')}"

exec "$JAVA_HOME/bin/java" \
  --add-exports java.base/javax.security.auth=ALL-UNNAMED \
  --add-exports java.base/sun.nio.ch=ALL-UNNAMED \
  --add-opens java.base/sun.nio.ch=ALL-UNNAMED \
  -Djdk.security.auth.login.config=/dev/null \
  -Djava.security.auth.login.config=/dev/null \
  -cp "$CLASSPATH" \
  "$MAIN_CLASS" "${ARGS[@]}"
