# Research: ES Index Mapping Analysis

- **Query**: Analyze all 5 existing ES mapping files for common patterns, settings, and determine 10-15 additional security index types
- **Scope**: Internal
- **Date**: 2026-07-10

## Findings

### 1. Common Field Template Pattern

All 5 existing mappings (`bigdata-sec-es/mappings/`) follow an identical structural template:

```json
{
  "index_patterns": ["sec-{type}-*"],
  "template": {
    "settings": { ... },
    "mappings": {
      "dynamic": "strict",
      "properties": { ... }
    }
  }
}
```

#### Mandatory Fields (present in all existing indices)

| Field | Type | Purpose |
|---|---|---|
| `@timestamp` | `date` (strict_date_optional_time||epoch_millis) | Event timestamp — used for ILM rollover, time-range queries, delta cursor |
| `device_id` | `keyword` | Source device identifier |
| `event_type` | `keyword` | Categorization (LOGIN, FILE_MODIFY, NETWORK_CONNECT, etc.) |
| `risk_level` | `keyword` | Security severity (LOW, MEDIUM, HIGH, CRITICAL) |
| `raw_log` | `text`, `index: false` | Original raw log text — stored but not indexed |

#### Additional Fields by Index

| Index | Unique Fields |
|---|---|
| **host_log** | `hostname`, `process_name`, `process_id`, `user_name`, `src_ip`, `dst_ip`, `file_path`, `file_hash`, `message` |
| **network_log** | `src_ip`, `src_port`, `dst_ip`, `dst_port`, `protocol`, `action`, `bytes_sent`, `bytes_received` |
| **app_log** | `app_name`, `app_version`, `hostname`, `user_name`, `session_id`, `http_method`, `http_path`, `http_status`, `response_time_ms` |
| **audit_log** | `user_name`, `action`, `target_type`, `target_id`, `source_ip`, `result`, `detail` |
| **auth_log** | `event.type`, `source.ip`, `destination.ip`, `host.name`, `auth.action`, `auth.user`, `auth.method`, `auth.result`, `auth.mfa_type`, `auth.session_id` |

#### Naming Convention Patterns

Two distinct naming conventions coexist:
- **ECS-like dotted naming**: `auth_log.json` uses `event.type`, `source.ip`, `destination.ip`, `host.name`, `auth.action`, etc.
- **Flat underscore naming**: `host_log.json`, `network_log.json`, `app_log.json`, `audit_log.json` use `device_id`, `src_ip`, `dst_ip`, `event_type`, etc.

This inconsistency should be normalized in Incr2.

### 2. Settings Pattern

```json
{
  "number_of_shards": 3,
  "number_of_replicas": 1,
  "refresh_interval": "30s",
  "index.lifecycle.name": "security-lifecycle",
  "index.lifecycle.rollover_alias": "sec-{type}"
}
```

**Exception**: `network_log.json` uses `number_of_shards: 5` (higher volume expected for network flows).

**ILM Policy** (`bigdata-sec-es/ilm/security-lifecycle.json`):
- **Hot** (0ms): rollover at 50GB or 1 day, priority 100
- **Warm** (30d): forcemerge → 1 segment, shrink → 1 shard, allocate to `data_warm`, priority 50
- **Delete** (180d): delete

### 3. Existing Indices Summary

| # | Index Prefix | Alias | Shards | Fields | Domain |
|---|---|---|---|---|---|
| 1 | `sec-host-*` | sec-host | 3 | 12 | Host/endpoint security |
| 2 | `sec-network-*` | sec-network | 5 | 12 | Network traffic/flow |
| 3 | `sec-app-*` | sec-app | 3 | 12 | Application security |
| 4 | `sec-audit-*` | sec-audit | 3 | 10 | Audit trail |
| 5 | `sec-auth-*` | sec-auth | 3 | 11 | Authentication |

### 4. Planned Index Types (from PRD)

The PRD at `.trellis/tasks/07-10-incr2-index-expansion/prd.md` specifies:
- **Goal**: Expand from 5 core to **15–20** ES security indices
- **Scope**: New index templates + sample data
- **No existing documentation** lists the planned index types — this is a greenfield design decision for the task

### 5. Deploy Mechanism Analysis

`deploy/bin/init-es-templates.sh` iterates over `bigdata-sec-es/mappings/*.json` with a glob loop:

```bash
for mapping in "${PROJECT_DIR}"/bigdata-sec-es/mappings/*.json; do
    index_type=$(basename "$mapping" .json)
    curl -s -X PUT "${ES_HOST}/_index_template/${index_type}" ...
done
```

**Assessment: Works as-is for 15+ indices.** The glob-based loop is file-system driven — adding new `.json` mapping files is sufficient. No script changes needed. The ILM policy is applied once before the loop and is shared across all indices, which is correct.

### 6. Files Found

| File | Description |
|---|---|
| `bigdata-sec-es/mappings/host_log.json` | Host security log mapping |
| `bigdata-sec-es/mappings/auth_log.json` | Authentication log mapping (ECS-style naming) |
| `bigdata-sec-es/mappings/audit_log.json` | Audit trail mapping |
| `bigdata-sec-es/mappings/app_log.json` | Application security mapping |
| `bigdata-sec-es/mappings/network_log.json` | Network security mapping (5 shards) |
| `bigdata-sec-es/ilm/security-lifecycle.json` | Shared ILM policy (50gb/1d rollover → 30d warm → 180d delete) |
| `deploy/bin/init-es-templates.sh` | Deploy script — glob-based, works for any count of mappings |

### 7. Recommendation: 10-15 Additional Security ES Index Types

The following 13 index types are recommended for a comprehensive SOC platform, organized by domain:

#### Network Security (3 indices)
| # | Index | Alias | Key Fields | Rationale |
|---|---|---|---|---|
| 6 | `sec-dns-*` | sec-dns | `query`, `query_type`, `response_code`, `answers`, `src_ip` | DNS query monitoring — critical for C2 detection, DNS tunneling |
| 7 | `sec-proxy-*` | sec-proxy | `src_ip`, `dst_url`, `http_method`, `status_code`, `user_agent`, `bytes` | Web proxy logs — visibility into outbound HTTP/S traffic |
| 8 | `sec-firewall-*` | sec-firewall | `src_ip`, `dst_ip`, `src_port`, `dst_port`, `protocol`, `action`, `rule_name` | Firewall allow/deny logs (separate from netflow due to different schema and volume) |

#### Endpoint Security (3 indices)
| # | Index | Alias | Key Fields | Rationale |
|---|---|---|---|---|
| 9 | `sec-process-*` | sec-process | `hostname`, `process_name`, `process_id`, `parent_process`, `cmdline`, `user` | Process creation/termination events — EDR-style behavioral analytics |
| 10 | `sec-file-*` | sec-file | `hostname`, `file_path`, `file_name`, `file_hash`, `file_size`, `operation` | File system events (create, modify, delete) — integrity monitoring |
| 11 | `sec-registry-*` | sec-registry | `hostname`, `key_path`, `value_name`, `old_value`, `new_value`, `operation` | Windows registry changes — persistence detection |

#### Cloud/Container Security (3 indices)
| # | Index | Alias | Key Fields | Rationale |
|---|---|---|---|---|
| 12 | `sec-cloud-*` | sec-cloud | `cloud_provider`, `account_id`, `region`, `resource_type`, `event_name`, `source_ip` | Cloud audit logs (AWS CloudTrail, Azure Monitor, GCP Audit Log) |
| 13 | `sec-container-*` | sec-container | `cluster`, `namespace`, `pod`, `container`, `image`, `action`, `user` | Kubernetes container events — pod creation, exec, RBAC changes |
| 14 | `sec-kubernetes-*` | sec-kubernetes | `cluster`, `namespace`, `resource_type`, `resource_name`, `operation`, `user`, `allowed` | Kubernetes audit logs — API server audit |

#### Threat Intelligence & Detection (3 indices)
| # | Index | Alias | Key Fields | Rationale |
|---|---|---|---|---|
| 15 | `sec-threat-*` | sec-threat | `threat_id`, `ioc_type`, `ioc_value`, `confidence`, `source`, `first_seen`, `tags` | Threat intel feeds — IoCs, STIX indicators, TAXII feeds |
| 16 | `sec-alert-*` | sec-alert | `rule_id`, `rule_name`, `severity`, `src_ip`, `dst_ip`, `user`, `hostname`, `status` | SIEM rule-generated alerts — correlated threats from rules |
| 17 | `sec-vulnerability-*` | sec-vuln | `hostname`, `cve_id`, `cvss_score`, `severity`, `port`, `service`, `plugin_id` | Vulnerability scan results — Nessus, Qualys, OpenVAS |

#### Email & Endpoint Management (2 indices)
| # | Index | Alias | Key Fields | Rationale |
|---|---|---|---|---|
| 18 | `sec-email-*` | sec-email | `sender`, `recipient`, `subject`, `attachment_name`, `attachment_hash`, `action`, `threat` | Email security — phishing detection, DLP events, SPF/DMARC |
| 19 | `sec-dlp-*` | sec-dlp | `user`, `device`, `rule_name`, `data_type`, `action`, `severity`, `content_snippet` | Data Loss Prevention events — content inspection matches |

#### Optional (1 index)
| # | Index | Alias | Key Fields | Rationale |
|---|---|---|---|---|
| 20 | `sec-database-*` | sec-database | `db_type`, `instance`, `user`, `query`, `query_type`, `rows_affected`, `source_ip` | Database audit logs — SQL injection detection, privilege misuse |

### Naming Convention Recommendation

To resolve the existing inconsistency in `auth_log.json` (ECS-style) vs other indices (flat naming):

**Adopt flat underscore naming** for all new indices to match the majority (4 out of 5) of existing indices, unless the ECS standard is being adopted project-wide. Key fields to normalize:
- `source.ip` → `source_ip` (or `src_ip`)
- `destination.ip` → `dest_ip` (or `dst_ip`)
- `host.name` → `hostname`
- `auth.action` → `action`
- `auth.user` → `user_name`
- `event.type` → `event_type`

## Caveats / Not Found

- No documentation explicitly listing the 10-15 planned additional index types was found
- The original implementation plan (`docs/plans/2026-07-09-soc-platform-implementation.md`) only covers the 5 core indices
- The naming convention inconsistency (`auth_log.json` vs the rest) needs a project-wide decision
- `network_log.json` with 5 shards is an outlier — consider whether high-volume indices (DNS, firewall, cloud) should also get 5 shards
