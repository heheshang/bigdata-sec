#!/usr/bin/env python3
"""
Seed all 19 ES index types with 1000 events each, then run AI analysis chain.
Usage: source .venv/bin/activate && python scripts/seed_all_indices.py
"""
import json, random, sys, uuid
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import requests

try:
    from scripts.generate_sample_data import INDEX_GENERATORS, _bulk_write
except ImportError:
    from generate_sample_data import INDEX_GENERATORS, _bulk_write

random.seed(42)
ES = "localhost:9200"
COUNT = 1000

# ---------------------------------------------------------------------------
# 5 original index generators — fields MUST match ES strict mapping
# ---------------------------------------------------------------------------
# sec-host: @timestamp, device_id, hostname, event_type, risk_level, message,
#            process_name, process_id, user_name, src_ip, dst_ip, file_path, file_hash, raw_log

def _gen_host():
    return {
        "@timestamp": datetime.now(timezone.utc).isoformat(),
        "device_id": f"host-{random.randint(1000,9999)}",
        "hostname": f"host-{random.choice(['web','db','app','worker','monitor'])}-{random.randint(1,50):03d}",
        "event_type": random.choice(["process_exec", "file_modify", "login", "logout", "system_update"]),
        "risk_level": random.choice(["low", "medium", "high", "critical"]),
        "message": f"Host event {uuid.uuid4().hex[:8]}",
        "process_name": random.choice(["sshd", "nginx", "python3", "java", "bash", "docker"]),
        "process_id": random.randint(1000, 99999),
        "user_name": random.choice(["root", "admin", "ssk", "jenkins", "ubuntu"]),
        "src_ip": f"10.0.{random.randint(0,255)}.{random.randint(1,254)}",
        "dst_ip": f"10.0.{random.randint(0,255)}.{random.randint(1,254)}",
        "file_path": f"/var/log/{random.choice(['syslog','auth.log','kern.log','dpkg.log'])}",
        "file_hash": uuid.uuid4().hex,
        "raw_log": f"<{random.randint(13,190)}>[host] sample event",
    }

# sec-network: @timestamp, device_id, event_type, risk_level, src_ip, src_port, dst_ip, dst_port, protocol, action, bytes_sent, bytes_received, raw_log
def _gen_network():
    return {
        "@timestamp": datetime.now(timezone.utc).isoformat(),
        "device_id": f"net-{random.randint(1000,9999)}",
        "event_type": random.choice(["connection", "flow", "session"]),
        "risk_level": random.choice(["low", "medium", "high", "critical"]),
        "src_ip": f"10.0.{random.randint(0,255)}.{random.randint(1,254)}",
        "src_port": random.randint(1024, 65535),
        "dst_ip": f"10.0.{random.randint(0,255)}.{random.randint(1,254)}",
        "dst_port": random.choice([22, 80, 443, 3306, 6379, 9092, 9200]),
        "protocol": random.choice(["tcp", "udp"]),
        "action": random.choice(["allow", "deny", "drop"]),
        "bytes_sent": random.randint(64, 65536),
        "bytes_received": random.randint(64, 65536),
        "raw_log": f"<{random.randint(13,190)}>[network] session",
    }

# sec-app: @timestamp, device_id, event_type, risk_level, app_name, app_version, hostname, user_name, session_id, http_method, http_path, http_status, response_time_ms, raw_log
def _gen_app():
    return {
        "@timestamp": datetime.now(timezone.utc).isoformat(),
        "device_id": f"app-{random.randint(1000,9999)}",
        "event_type": random.choice(["access", "error", "audit", "performance"]),
        "risk_level": random.choice(["low", "medium", "high", "critical"]),
        "app_name": random.choice(["bigdata-sec-api", "web-portal", "data-platform", "report-service", "alert-manager"]),
        "app_version": f"{random.randint(1,5)}.{random.randint(0,9)}.{random.randint(0,99)}",
        "hostname": f"app-{random.randint(1,10):03d}",
        "user_name": random.choice(["admin", "ssk", "analyst", "viewer"]),
        "session_id": uuid.uuid4().hex[:16],
        "http_method": random.choice(["GET", "POST", "PUT", "DELETE"]),
        "http_path": random.choice(["/api/v1/search", "/api/v1/alert", "/api/v1/config", "/api/v1/report", "/api/v1/auth"]),
        "http_status": random.choice([200, 201, 400, 403, 404, 500]),
        "response_time_ms": random.randint(5, 5000),
        "raw_log": f"<{random.randint(13,190)}>[app] request",
    }

# sec-audit: @timestamp, device_id, event_type, risk_level, user_name, action, target_type, target_id, source_ip, result, detail, raw_log
def _gen_audit():
    return {
        "@timestamp": datetime.now(timezone.utc).isoformat(),
        "device_id": f"audit-{random.randint(1000,9999)}",
        "event_type": random.choice(["user_action", "config_change", "permission_change", "system_event"]),
        "risk_level": random.choice(["low", "medium", "high", "critical"]),
        "user_name": random.choice(["admin", "ssk", "operator", "analyst"]),
        "action": random.choice(["read", "write", "delete", "execute"]),
        "target_type": random.choice(["config", "file", "user", "permission"]),
        "target_id": uuid.uuid4().hex[:8],
        "source_ip": f"10.0.{random.randint(0,255)}.{random.randint(1,254)}",
        "result": random.choice(["success", "failure", "denied"]),
        "detail": f"Actor performed {random.choice(['config change', 'file access', 'permission grant'])}",
        "raw_log": f"<{random.randint(13,190)}>[audit] event",
    }

# sec-auth: @timestamp, event_type, risk_level, device_id, raw_log, src_ip, dst_ip, hostname, message, action, user_name, auth_method, auth_result, mfa_type, session_id
def _gen_auth():
    return {
        "@timestamp": datetime.now(timezone.utc).isoformat(),
        "event_type": random.choice(["login", "logout", "failed_login", "password_change", "mfa_challenge"]),
        "risk_level": random.choice(["low", "medium", "high", "critical"]),
        "device_id": f"auth-{random.randint(1000,9999)}",
        "raw_log": f"<{random.randint(13,190)}>[auth] authentication attempt",
        "src_ip": f"10.0.{random.randint(0,255)}.{random.randint(1,254)}",
        "dst_ip": f"10.0.{random.randint(0,255)}.{random.randint(1,254)}",
        "hostname": f"host-{random.randint(1,100):03d}",
        "message": f"Auth event {uuid.uuid4().hex[:8]}",
        "action": random.choice(["login", "logout", "challenge"]),
        "user_name": random.choice(["admin", "ssk", "operator", "analyst", "jenkins", "root"]),
        "auth_method": random.choice(["password", "ldap", "saml", "oauth", "cert"]),
        "auth_result": random.choice(["success", "failure", "locked", "mfa_required"]),
        "mfa_type": random.choice(["totp", "sms", "push", "none"]),
        "session_id": uuid.uuid4().hex[:16],
    }

ORIGINAL_GENERATORS = {
    "host": _gen_host,
    "network": _gen_network,
    "app": _gen_app,
    "audit": _gen_audit,
    "auth": _gen_auth,
}

def _refresh_indices():
    today = datetime.now(timezone.utc).strftime("%Y.%m.%d")
    for idx_type in sorted(list(ORIGINAL_GENERATORS) + [k for k in INDEX_GENERATORS if INDEX_GENERATORS[k].get("gen")]):
        index = f"sec-{idx_type}-{today}"
        try:
            requests.post(f"http://{ES}/{index}/_refresh", timeout=5)
        except Exception:
            pass

def _run_chain():
    _refresh_indices()
    print("\n[2/2] Running Python AI analysis chain...")
    from bigdata_sec.report.report_generator import ReportGenerator

    # Query ES: fetch 20 events from each of 19 indices
    bundles = []
    today = datetime.now(timezone.utc).strftime("%Y.%m.%d")
    for idx_type in sorted(list(ORIGINAL_GENERATORS) + [k for k in INDEX_GENERATORS if INDEX_GENERATORS[k].get("gen")]):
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
            print(f"  [WARN] {index}: no hits")
            continue

        events = [h["_source"] for h in hits]
        entities = set()
        for e in events:
            for field in ("src_ip", "user_name", "hostname", "source_ip", "dst_ip"):
                val = e.get(field)
                if val:
                    entities.add(val)
        entity_type = "ip" if all(c.isdigit() or c == "." for c in next(iter(entities), ".")) else "unknown"

        bundles.append({
            "entity": {"type": entity_type, "value": next(iter(entities), "unknown")},
            "source_index": f"sec-{idx_type}-*",
            "statistics": {"event_count": len(events)},
            "timeline": [
                {"ts": e.get("@timestamp", ""), "event_type": e.get("event_type", ""),
                 "risk_level": e.get("risk_level", ""), "device_id": e.get("device_id", "")}
                for e in events[:10]
            ],
        })
        print(f"  {idx_type}: {len(events)} events, {len(entities)} entities")

    rg = ReportGenerator()
    report = rg.build_report(bundles, {"task_id": 999, "task_name": "E2E Full Pipeline Test"})
    md = rg.to_markdown(report)

    out = Path("/tmp/sec-report-output.md")
    out.write_text(md, encoding="utf-8")
    print(f"\n[OK] Report written to {out} ({len(md)} chars)")
    print(f"[OK] Cross-index evidence chains: {len(report['cross_index_evidence_chain'])}")
    print(f"[OK] High-risk entities: {len(report['high_risk_entities'])}")
    return report

def main():
    # Step 1: delete and regenerate
    for idx_type in sorted(ORIGINAL_GENERATORS):
        gen = ORIGINAL_GENERATORS[idx_type]
        sys.stdout.write(f"[1/2] Generating {COUNT} {idx_type} events... ")
        sys.stdout.flush()
        events = [gen() for _ in range(COUNT)]
        _bulk_write(events, idx_type, ES)
    for idx_type, cfg in sorted(INDEX_GENERATORS.items()):
        if not cfg.get("gen"):
            continue
        sys.stdout.write(f"[1/2] Generating {COUNT} {idx_type} events... ")
        sys.stdout.flush()
        events = [cfg["gen"]() for _ in range(COUNT)]
        _bulk_write(events, idx_type, ES)

    report = _run_chain()
    print("\nDone!")

if __name__ == "__main__":
    main()
