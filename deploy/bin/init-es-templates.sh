#!/bin/bash
set -euo pipefail

# init-es-templates.sh — Apply ILM policy and index templates
# Usage: ./init-es-templates.sh [es_host]

ES_HOST="${1:-http://localhost:9200}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="${SCRIPT_DIR}/../.."

echo "=== Applying ILM policy ==="
curl -s -X PUT "${ES_HOST}/_ilm/policy/security-lifecycle" \
    -H "Content-Type: application/json" \
    -d @"${PROJECT_DIR}/bigdata-sec-es/ilm/security-lifecycle.json" | jq .

echo ""
echo "=== Applying index templates ==="
for mapping in "${PROJECT_DIR}"/bigdata-sec-es/mappings/*.json; do
    index_type=$(basename "$mapping" .json)
    echo "  → Applying template: ${index_type}"
    curl -s -X PUT "${ES_HOST}/_index_template/${index_type}" \
        -H "Content-Type: application/json" \
        -d @"$mapping" | jq .
done

echo ""
echo "=== Done ==="
echo "Verify templates:"
curl -s "${ES_HOST}/_index_template" | jq '.index_templates[].name'
