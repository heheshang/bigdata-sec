# Research: ES Index Deployment Mechanism Analysis

- **Query**: Analyze `deploy/bin/init-es-templates.sh` — does it work for 15+ indices?
- **Scope**: Internal
- **Date**: 2026-07-10

## Findings

### 1. Script Overview

File: `deploy/bin/init-es-templates.sh`

The script is deliberately simple — 29 lines:

```bash
#!/bin/bash
set -euo pipefail

ES_HOST="${1:-http://localhost:9200}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="${SCRIPT_DIR}/../.."

# Step 1: Apply ILM policy (once, shared)
curl -s -X PUT "${ES_HOST}/_ilm/policy/security-lifecycle" \
    -H "Content-Type: application/json" \
    -d @"${PROJECT_DIR}/bigdata-sec-es/ilm/security-lifecycle.json" | jq .

# Step 2: Apply each index template (loop)
for mapping in "${PROJECT_DIR}"/bigdata-sec-es/mappings/*.json; do
    index_type=$(basename "$mapping" .json)
    echo "  → Applying template: ${index_type}"
    curl -s -X PUT "${ES_HOST}/_index_template/${index_type}" \
        -H "Content-Type: application/json" \
        -d @"$mapping" | jq .
done

# Step 3: Verification
curl -s "${ES_HOST}/_index_template" | jq '.index_templates[].name'
```

### 2. Scalability Assessment

| Concern | Analysis | Verdict |
|---|---|---|
| **File discovery** | Uses glob `mappings/*.json` — new `.json` files auto-included | ✅ Works for any count |
| **API calls per index** | 1 PUT + 1 response per index → 15 calls ≈ 3-5s total | ✅ No issue |
| **ILM re-application** | ILM policy applied once, not per-index — reused by all templates | ✅ Correct |
| **Error handling** | `set -euo pipefail` stops on any error | ⚠️ Stops on first failure — may leave partial state |
| **Idempotency** | `PUT /_index_template/{name}` is idempotent — re-runs safe | ✅ Safe to re-run |
| **Ordering** | No dependency between templates — any order works | ✅ No issue |
| **Auth** | No auth headers sent (assumes security disabled or localhost) | ⚠️ Won't work with ES security enabled |
| **`jq` dependency** | Requires `jq` for response parsing | ⚠️ Minor, but not always installed |

### 3. Recommended Changes for Production

While the script **works as-is** for 15+ indices, these improvements are recommended:

1. **Auth support**: Add flags/environment for `ES_USER`/`ES_PASSWORD`
2. **Continue-on-error option**: Some templates may already exist; add `-w "%{http_code}"` check or `--fail` flag only for true errors
3. **Parallel apply**: For 20+ templates, `xargs -P 4 curl` could speed up initial deployments
4. **TLS support**: Add `--insecure` or CA cert flag
5. **Verification enhancement**: Currently lists all template names but doesn't validate content

### 4. Integration Points

#### Docker Compose (`docker/docker-compose.yml`)
- ES container runs on `localhost:9200` with `xpack.security.enabled=false`
- The `init-es-templates.sh` script would be called after ES is healthy (e.g., via `depends_on` or entrypoint wrapper)

#### EsIndexManager (Java)
- `bigdata-sec-common/.../EsIndexManager.java` has an in-code alternative:
  - `applyIndexTemplate(name, mappingJson)` — PUT `/_index_template/{name}`
  - `applyIlmPolicy(name, policyJson)` — PUT `/_ilm/policy/{name}`
  - `bootstrapIndex(alias)` — CREATE first generation index + write alias
- The Java class is the runtime equivalent for production deployments

### 5. Files Found

| File | Description |
|---|---|
| `deploy/bin/init-es-templates.sh` | Shell script — glob-loop over `mappings/*.json` |
| `bigdata-sec-es/ilm/security-lifecycle.json` | Shared ILM policy |
| `bigdata-sec-es/mappings/*.json` | 5 existing index templates |
| `docker/docker-compose.yml` | Dev environment — ES on :9200, no security |
| `bigdata-sec-common/.../EsIndexManager.java` | Java equivalent for template/ILM management |

## Caveats / Not Found

- No CI/CD pipeline integration exists yet — this script is run manually or as part of a deploy step
- The script is notably simpler than the version in the original implementation plan (`docs/plans/2026-07-09-soc-platform-implementation.md` Task 5.2), which had auth headers, HTTPS, and error handling
- There is no bootstrapping logic that creates the first generation index (e.g., `sec-host-000001`) — only ILM + templates are applied. The first write to the alias creates the initial index
