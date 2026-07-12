#!/usr/bin/env python3
"""Run full Python AI analysis chain on existing ES data."""
import json, sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import requests

ES = "localhost:9200"
today = datetime.now(timezone.utc).strftime("%Y.%m.%d")

# All 19 index types
ALL_INDEX_TYPES = [
    "host", "network", "app", "audit", "auth",
    "dns", "proxy", "firewall", "process", "file", "registry",
    "cloud", "container", "kubernetes", "threat", "alert",
    "vulnerability", "email", "dlp",
]

# Refresh all indices first
print("Refreshing all indices...")
for idx_type in ALL_INDEX_TYPES:
    try:
        requests.post(f"http://{ES}/sec-{idx_type}-{today}/_refresh", timeout=5)
    except Exception:
        pass

# Query ES and build bundles
print("Querying ES...")
bundles = []
for idx_type in sorted(ALL_INDEX_TYPES):
    index = f"sec-{idx_type}-{today}"
    resp = requests.get(
        f"http://{ES}/{index}/_search",
        json={"size": 20, "query": {"match_all": {}}, "_source": True},
        timeout=10,
    )
    if resp.status_code != 200:
        print(f"  [WARN] {index}: ES query failed ({resp.status_code})")
        continue
    hits = resp.json().get("hits", {}).get("hits", [])
    if not hits:
        count = requests.get(f"http://{ES}/{index}/_count", timeout=5).json().get("count", 0)
        print(f"  [WARN] {index}: 0 searchable hits (count={count})")
        continue

    events = [h["_source"] for h in hits]
    entities = set()
    for e in events:
        for field in ("src_ip", "user_name", "hostname", "source_ip", "dst_ip"):
            val = e.get(field)
            if val:
                entities.add(val)

    entity_type = "ip" if entities and all(c.isdigit() or c == "." for c in next(iter(entities), ".")) else "unknown"
    sample_entity = next(iter(entities)) if entities else "unknown"

    bundles.append({
        "entity": {"type": entity_type, "value": sample_entity},
        "source_index": f"sec-{idx_type}-*",
        "statistics": {"event_count": len(events)},
        "timeline": [
            {"ts": e.get("@timestamp", ""), "event_type": e.get("event_type", ""),
             "risk_level": e.get("risk_level", ""), "device_id": e.get("device_id", "")}
            for e in events[:10]
        ],
    })
    print(f"  {idx_type}: {len(events)} events, {len(entities)} entities")

# Build report
from bigdata_sec.report.report_generator import ReportGenerator

rg = ReportGenerator()
report = rg.build_report(bundles, {"task_id": 999, "task_name": "E2E Full Pipeline Test"})
md = rg.to_markdown(report)

out = Path("/tmp/sec-report-output.md")
out.write_text(md, encoding="utf-8")
print(f"\n[OK] Report written to {out} ({len(md)} chars)")
print(f"[OK] Cross-index evidence chains: {len(report['cross_index_evidence_chain'])}")
print(f"[OK] High-risk entities: {len(report['high_risk_entities'])}")

# Print summary
print(f"\n--- Report Preview ---")
print(md[:800])
