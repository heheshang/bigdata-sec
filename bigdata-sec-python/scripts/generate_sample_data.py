#!/usr/bin/env python3
"""
Generate sample security events for dev/testing.

Supports all 14 new index types plus the original 5 (host, network,
app, audit, auth). Outputs NDJSON to stdout (--dry-run) or bulk-indexes
directly into Elasticsearch.

Usage:
    # Dry-run: print 100 DNS events as NDJSON
    python generate_sample_data.py --index dns --count 100 --dry-run

    # Write 500 firewall events to ES
    python generate_sample_data.py --index firewall --count 500 \\
        --es-hosts localhost:9200

    # Generate all index types, 50 each
    for idx in dns proxy firewall process file registry cloud container \\
              kubernetes threat alert vulnerability email dlp; do
        python generate_sample_data.py --index "$idx" --count 50 --dry-run
    done
"""

import argparse
import json
import random
import sys
import uuid
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, List, Optional

random.seed(42)

# ---------------------------------------------------------------------------
# IP / timestamp helpers
# ---------------------------------------------------------------------------

_PRIVATE_IPS = [
    "10.0.{}.{}",
    "172.16.{}.{}",
    "192.168.{}.{}",
]


def _rand_ip() -> str:
    """Generate a random private-IP address."""
    tmpl = random.choice(_PRIVATE_IPS)
    return tmpl.format(random.randint(0, 255), random.randint(1, 254))


def _public_ip() -> str:
    """Generate a random public IP."""
    return ".".join(str(random.randint(1, 254)) for _ in range(4))


def _ts() -> str:
    """Current UTC timestamp in ISO8601."""
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _ts_delta(hours: int = -1) -> str:
    """Timestamp offset by *hours* from now."""
    dt = datetime.now(timezone.utc) + timedelta(hours=hours)
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def _pick(*choices: str) -> str:
    return random.choice(choices)


# ---------------------------------------------------------------------------
# Per-index generators
# ---------------------------------------------------------------------------

def _gen_dns() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "dns_query",
        "risk_level": _pick("low", "medium"),
        "device_id": f"dns-{random.randint(1, 50)}",
        "raw_log": f"dns query {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _public_ip(),
        "hostname": f"host-{random.randint(1, 50)}.corp.local",
        "user_name": _pick("alice", "bob", "charlie", "system"),
        "message": f"DNS query for example{random.randint(0, 999)}.com",
        "query": f"example{random.randint(0, 999)}.com",
        "query_type": _pick("A", "AAAA", "CNAME", "MX", "TXT"),
        "response_code": _pick("NOERROR", "NOERROR", "NOERROR", "NXDOMAIN"),
        "answers": _public_ip(),
        "protocol": _pick("UDP", "TCP"),
        "response_time_ms": random.randint(1, 500),
    }


def _gen_proxy() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "proxy_request",
        "risk_level": _pick("low", "low", "medium", "high"),
        "device_id": f"proxy-{random.randint(1, 20)}",
        "raw_log": f"proxy request {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _public_ip(),
        "hostname": f"proxy-{random.randint(1, 10)}.corp.local",
        "user_name": _pick("alice", "bob", "system"),
        "message": f"HTTP proxy request {uuid.uuid4().hex[:8]}",
        "dst_url": _pick(
            "https://example.com/page1",
            "https://api.example.com/data",
            "https://cdn.example.com/assets/js/main.js",
            "http://malware.example.com/evil.exe",
        ),
        "http_method": _pick("GET", "GET", "GET", "POST", "CONNECT"),
        "status_code": _pick(200, 200, 200, 301, 403, 404, 500),
        "user_agent": _pick(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Safari/605",
            "curl/7.79.1",
            "Python-urllib/3.11",
        ),
        "bytes_sent": random.randint(200, 5000),
        "bytes_received": random.randint(500, 500_000),
        "content_type": _pick("text/html", "application/json", "image/png", ""),
        "category": _pick("productivity", "social_media", "streaming", "unknown"),
    }


def _gen_firewall() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "firewall_alert",
        "risk_level": _pick("low", "medium", "high", "critical"),
        "device_id": f"fw-{random.randint(1, 50)}",
        "raw_log": f"firewall event {uuid.uuid4().hex[:12]}",
        "src_ip": _public_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"fw-{random.randint(1, 10)}.corp.local",
        "user_name": _pick("", "", "", "admin"),
        "message": f"Firewall blocked inbound connection {uuid.uuid4().hex[:8]}",
        "src_port": random.randint(1024, 65535),
        "dst_port": _pick(22, 80, 443, 3389, 8443, 3306),
        "protocol": _pick("TCP", "TCP", "TCP", "UDP", "ICMP"),
        "action": _pick("ALLOW", "ALLOW", "DENY", "DENY", "DROP"),
        "rule_name": _pick(
            "allow-http-outbound",
            "allow-https-outbound",
            "block-ssh-inbound",
            "block-rdp-inbound",
            "default-deny-all",
        ),
        "rule_id": f"rule-{random.randint(1000, 9999)}",
        "bytes_sent": random.randint(40, 1500),
        "bytes_received": random.randint(40, 10_000),
    }


def _gen_process() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "process_create",
        "risk_level": _pick("low", "low", "medium", "high"),
        "device_id": f"endpoint-{random.randint(1, 200)}",
        "raw_log": f"process event {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"desktop-{random.randint(1, 100)}.corp.local",
        "user_name": _pick("alice", "bob", "charlie", "SYSTEM"),
        "message": f"New process created {uuid.uuid4().hex[:8]}",
        "process_name": _pick(
            "chrome.exe", "explorer.exe", "powershell.exe",
            "cmd.exe", "python.exe", "svchost.exe", "notepad.exe",
        ),
        "process_id": random.randint(1000, 65535),
        "parent_process": _pick(
            "explorer.exe", "services.exe", "svchost.exe", "winlogon.exe",
        ),
        "parent_pid": random.randint(100, 9999),
        "cmdline": _pick(
            "C:\\Program Files\\Google\\Chrome\\chrome.exe --flag-switches-begin",
            "powershell.exe -EncodedCommand SQBFAFgAKABOAGUAdwAtAE8AYgBqAGUAYwB0",
            "C:\\Windows\\System32\\cmd.exe /c dir",
            "python3 /opt/scripts/collector.py --config /etc/agent.yaml",
        ),
        "pid": random.randint(1000, 65535),
        "thread_id": random.randint(1, 500),
    }


def _gen_file() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "file_event",
        "risk_level": _pick("low", "low", "medium", "critical"),
        "device_id": f"endpoint-{random.randint(1, 200)}",
        "raw_log": f"file event {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"desktop-{random.randint(1, 100)}.corp.local",
        "user_name": _pick("alice", "bob", "system"),
        "message": f"File modification detected {uuid.uuid4().hex[:8]}",
        "file_path": _pick(
            "/Users/alice/Documents/report.docx",
            "/etc/passwd",
            "C:\\Windows\\System32\\drivers\\etc\\hosts",
            "/tmp/malicious.sh",
            "/var/log/auth.log",
        ),
        "file_name": _pick("report.docx", "passwd", "hosts", "malicious.sh", "auth.log"),
        "file_hash": uuid.uuid4().hex,
        "file_size": random.randint(100, 10_000_000),
        "operation": _pick("CREATE", "WRITE", "DELETE", "RENAME", "READ"),
        "process_name": _pick("explorer.exe", "powershell.exe", "chrome.exe", "python.exe"),
    }


def _gen_registry() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "registry_event",
        "risk_level": _pick("low", "low", "medium", "high"),
        "device_id": f"endpoint-{random.randint(1, 200)}",
        "raw_log": f"registry event {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"desktop-{random.randint(1, 100)}.corp.local",
        "user_name": _pick("alice", "bob", "SYSTEM"),
        "message": f"Registry key modified {uuid.uuid4().hex[:8]}",
        "key_path": _pick(
            "HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Run",
            "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce",
            "HKLM\\SYSTEM\\CurrentControlSet\\Services\\svchost",
            "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Explorer",
        ),
        "value_name": _pick("MalwareBypass", "Debugger", "SecurityHealth", "UpdateCheck"),
        "old_value": _pick("0", "disabled", ""),
        "new_value": _pick("1", "enabled", "C:\\Windows\\System32\\evil.exe"),
        "operation": _pick("CREATE", "MODIFY", "DELETE"),
        "process_name": _pick("regedit.exe", "powershell.exe", "svchost.exe"),
    }


def _gen_cloud() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "cloud_api_call",
        "risk_level": _pick("info", "low", "medium", "high"),
        "device_id": f"cloud-{random.randint(1, 50)}",
        "raw_log": f"cloud event {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _public_ip(),
        "hostname": f"cloud-{random.randint(1, 20)}.internal",
        "user_name": _pick("admin", "devops", "ci-bot", "attacker"),
        "message": f"Cloud API call {uuid.uuid4().hex[:8]}",
        "cloud_provider": _pick("aws", "azure", "gcp"),
        "account_id": str(random.randint(100_000_000, 999_999_999)),
        "region": _pick("us-east-1", "eu-west-1", "ap-northeast-1", "cn-north-1"),
        "resource_type": _pick("ec2:instance", "s3:bucket", "iam:role", "rds:instance"),
        "resource_id": f"res-{uuid.uuid4().hex[:8]}",
        "event_name": _pick(
            "RunInstances", "CreateBucket", "PutBucketPolicy",
            "AuthorizeSecurityGroupIngress", "ConsoleLogin",
        ),
        "source_ip": _public_ip(),
        "user_identity": _pick("arn:aws:iam::123456:user/admin", "root"),
        "request_params": json.dumps({
            "InstanceType": "t3.micro",
            "ImageId": "ami-12345678",
        }),
        "response_status": _pick("200", "200", "200", "403", "500"),
        "error_code": "",
    }


def _gen_container() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "container_event",
        "risk_level": _pick("low", "low", "medium", "high"),
        "device_id": f"container-{random.randint(1, 50)}",
        "raw_log": f"container event {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"node-{random.randint(1, 20)}.k8s.internal",
        "user_name": _pick("system:admin", "developer", "ci-bot"),
        "message": f"Container lifecycle event {uuid.uuid4().hex[:8]}",
        "cluster": _pick("prod-us-east", "staging-eu", "dev-cn"),
        "namespace": _pick("default", "kube-system", "monitoring", "security"),
        "pod": f"pod-{uuid.uuid4().hex[:6]}",
        "container": _pick("nginx", "sidecar", "agent", "redis", "api-server"),
        "image": _pick(
            "nginx:1.25", "python:3.11-slim", "alpine:3.19",
            "gcr.io/google-containers/pause:3.9",
        ),
        "action": _pick("CREATE", "START", "STOP", "DELETE"),
        "reason": _pick("", "OOMKilled", "CrashLoopBackOff", "Completed"),
    }


def _gen_kubernetes() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "kubernetes_audit",
        "risk_level": _pick("info", "low", "medium", "high"),
        "device_id": f"k8s-api-{random.randint(1, 10)}",
        "raw_log": f"kubernetes audit event {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"node-{random.randint(1, 20)}.k8s.internal",
        "user_name": _pick("admin", "developer", "system:serviceaccount:monitoring:prometheus"),
        "message": f"Kubernetes API request {uuid.uuid4().hex[:8]}",
        "cluster": _pick("prod-us-east", "staging-eu"),
        "namespace": _pick("default", "kube-system", "security"),
        "resource_type": _pick("pods", "deployments", "services", "secrets", "configmaps"),
        "resource_name": f"res-{uuid.uuid4().hex[:8]}",
        "operation": _pick("CREATE", "UPDATE", "DELETE", "GET", "LIST"),
        "allowed": _pick(True, True, True, False),
        "source_ip": _public_ip(),
        "user_groups": _pick(
            "system:masters,admin",
            "system:authenticated",
            "system:serviceaccounts",
        ),
        "request_uri": _pick(
            "/api/v1/namespaces/default/pods",
            "/apis/apps/v1/namespaces/default/deployments",
            "/api/v1/namespaces/kube-system/secrets",
        ),
    }


def _gen_threat() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "threat_intel",
        "risk_level": "high",
        "device_id": f"threat-{random.randint(1, 20)}",
        "raw_log": f"threat intelligence {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _public_ip(),
        "hostname": "",
        "user_name": "",
        "message": f"Threat intelligence feed update {uuid.uuid4().hex[:8]}",
        "threat_id": f"T-{uuid.uuid4().hex[:8].upper()}",
        "ioc_type": _pick("ip", "domain", "hash", "url"),
        "ioc_value": _pick(
            "185.130.5.100",
            "evil-malware.xyz",
            "a" * 64,
            "http://malicious.example.com/payload",
        ),
        "confidence": round(random.uniform(0.5, 1.0), 2),
        "severity": _pick("low", "medium", "high", "critical"),
        "source": _pick("alienvault", "virustotal", "abusech", "misp"),
        "first_seen": _ts_delta(-168),
        "last_seen": _ts(),
        "tags": _pick(
            "malware,trojan,emotet",
            "phishing,credential-theft",
            "botnet,cnc",
            "ransomware,lockbit",
        ),
        "description": "Known malicious indicator from trusted feed.",
        "reference_url": f"https://example.com/threat/{uuid.uuid4().hex[:8]}",
    }


def _gen_alert() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "security_alert",
        "risk_level": _pick("medium", "high", "critical"),
        "device_id": f"siem-{random.randint(1, 10)}",
        "raw_log": f"alert event {uuid.uuid4().hex[:12]}",
        "src_ip": _public_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"host-{random.randint(1, 50)}.corp.local",
        "user_name": _pick("alice", "bob", "unknown"),
        "message": f"Alert triggered by correlation rule {uuid.uuid4().hex[:8]}",
        "rule_id": f"rule-{random.randint(1000, 9999)}",
        "rule_name": _pick(
            "Multiple Failed Logins",
            "Malware Signature Detected",
            "Data Exfiltration Attempt",
            "Brute Force Detection",
        ),
        "severity": _pick("low", "medium", "high", "critical"),
        "status": _pick("open", "open", "in_progress", "closed"),
        "alert_type": _pick("correlation", "signature", "anomaly", "rule_match"),
        "tags": _pick(
            "network,malware",
            "endpoint,ransomware",
            "cloud,iam",
            "email,phishing",
        ),
        "description": "Alert triggered by security rule.",
    }


def _gen_vulnerability() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "vulnerability_scan",
        "risk_level": _pick("medium", "high", "critical"),
        "device_id": f"scanner-{random.randint(1, 10)}",
        "raw_log": f"vulnerability {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"target-{random.randint(1, 100)}.corp.local",
        "user_name": "",
        "message": f"Vulnerability detected by scanner {uuid.uuid4().hex[:8]}",
        "cve_id": f"CVE-2026-{random.randint(1000, 9999)}",
        "cvss_score": round(random.uniform(4.0, 10.0), 1),
        "severity": _pick("medium", "medium", "high", "critical"),
        "port": _pick(22, 80, 443, 3389, 8080, 8443),
        "service": _pick("ssh", "http", "https", "rdp", "tomcat"),
        "plugin_id": random.randint(10000, 99999),
        "plugin_name": _pick(
            "SSL/TLS Weak Cipher Suite",
            "Apache Struts RCE",
            "SMB Signing Disabled",
            "Default Credentials",
        ),
        "description": "Vulnerability description placeholder.",
        "solution": "Apply vendor patch or mitigation.",
        "proof": "Proof of concept output here.",
    }


def _gen_email() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "email_event",
        "risk_level": _pick("low", "medium", "high"),
        "device_id": f"mail-{random.randint(1, 20)}",
        "raw_log": f"email event {uuid.uuid4().hex[:12]}",
        "src_ip": _public_ip(),
        "dst_ip": _rand_ip(),
        "hostname": f"mail-gw-{random.randint(1, 5)}.corp.local",
        "user_name": _pick("alice", "bob", "charlie"),
        "message": f"Email event captured {uuid.uuid4().hex[:8]}",
        "sender": _pick(
            "attacker@example.com",
            "newsletter@spam.com",
            "user@corp.local",
        ),
        "recipient": _pick(
            "alice@corp.local",
            "bob@corp.local",
            "admin@corp.local",
        ),
        "subject": _pick(
            "RE: Invoice",
            "Urgent: Action Required",
            "Security Alert",
            "Weekly Report",
        ),
        "attachment_name": _pick(
            "invoice.pdf.exe",
            "document.docm",
            "report.xlsx",
            "",
        ),
        "attachment_hash": uuid.uuid4().hex if random.random() > 0.5 else "",
        "action": _pick("ALLOW", "ALLOW", "BLOCK", "QUARANTINE"),
        "threat": _pick("", "", "malware", "phishing", "spam"),
        "message_id": f"<{uuid.uuid4().hex[:20]}@mail.corp.local>",
        "size": random.randint(1000, 10_000_000),
    }


def _gen_dlp() -> Dict[str, Any]:
    return {
        "@timestamp": _ts(),
        "event_type": "dlp_alert",
        "risk_level": _pick("medium", "high", "critical"),
        "device_id": f"endpoint-{random.randint(1, 200)}",
        "raw_log": f"dlp event {uuid.uuid4().hex[:12]}",
        "src_ip": _rand_ip(),
        "dst_ip": _public_ip(),
        "hostname": f"desktop-{random.randint(1, 100)}.corp.local",
        "user_name": _pick("alice", "bob", "charlie"),
        "message": f"Data loss prevention alert {uuid.uuid4().hex[:8]}",
        "rule_name": _pick(
            "PCI-DSS Data Detection",
            "PII Detection",
            "Code Upload Block",
            "Confidential Document",
        ),
        "data_type": _pick(
            "credit_card",
            "ssn",
            "source_code",
            "confidential_document",
        ),
        "action": _pick("BLOCK", "BLOCK", "WARN", "LOG"),
        "severity": _pick("medium", "high", "critical"),
        "content_snippet": "**** **** **** 4532" if random.random() > 0.5 else "redacted",
        "destination": _pick(
            "usb_drive",
            "cloud_upload",
            "email",
            "web_upload",
        ),
        "file_name": _pick(
            "customer_data.xlsx",
            "source_code.tar.gz",
            "passwords.txt",
            "budget_2026.pdf",
        ),
    }


# ---------------------------------------------------------------------------
# Generator registry
# ---------------------------------------------------------------------------

INDEX_GENERATORS: Dict[str, Dict[str, Any]] = {
    # Original 5 indices (for completeness)
    "host": {"generator": None, "shards": 3, "description": "Host/endpoint events (existing)"},
    "network": {"generator": None, "shards": 5, "description": "Network flow events (existing)"},
    "app": {"generator": None, "shards": 3, "description": "Application events (existing)"},
    "audit": {"generator": None, "shards": 3, "description": "Audit log events (existing)"},
    "auth": {"generator": None, "shards": 3, "description": "Authentication events (existing)"},
    # 14 new indices
    "dns": {"gen": _gen_dns, "shards": 5, "description": "DNS query events"},
    "proxy": {"gen": _gen_proxy, "shards": 3, "description": "Web proxy events"},
    "firewall": {"gen": _gen_firewall, "shards": 5, "description": "Firewall events"},
    "process": {"gen": _gen_process, "shards": 3, "description": "Process creation events"},
    "file": {"gen": _gen_file, "shards": 3, "description": "File system events"},
    "registry": {"gen": _gen_registry, "shards": 3, "description": "Registry events"},
    "cloud": {"gen": _gen_cloud, "shards": 5, "description": "Cloud API call events"},
    "container": {"gen": _gen_container, "shards": 3, "description": "Container lifecycle events"},
    "kubernetes": {"gen": _gen_kubernetes, "shards": 3, "description": "Kubernetes audit events"},
    "threat": {"gen": _gen_threat, "shards": 3, "description": "Threat intelligence events"},
    "alert": {"gen": _gen_alert, "shards": 3, "description": "Security alert events"},
    "vulnerability": {"gen": _gen_vulnerability, "shards": 3, "description": "Vulnerability scan events"},
    "email": {"gen": _gen_email, "shards": 3, "description": "Email security events"},
    "dlp": {"gen": _gen_dlp, "shards": 3, "description": "Data loss prevention events"},
}


# ---------------------------------------------------------------------------
# Bulk-ES writer
# ---------------------------------------------------------------------------

def _bulk_write(events: List[Dict[str, Any]], index_type: str, es_hosts: str) -> None:
    """Write events to Elasticsearch using the bulk API."""
    try:
        import requests
    except ImportError:
        print(
            "[ERROR] requests library required for ES write mode.\n"
            "  pip install requests\n"
            "  Or use --dry-run to print NDJSON to stdout.",
            file=sys.stderr,
        )
        sys.exit(1)

    url = f"http://{es_hosts}/_bulk"
    body_lines: List[str] = []
    for event in events:
        action = json.dumps({"index": {"_index": f"sec-{index_type}-{datetime.now(timezone.utc).strftime('%Y.%m.%d')}"}})
        body_lines.append(action)
        body_lines.append(json.dumps(event))

    payload = "\n".join(body_lines) + "\n"
    resp = requests.post(url, data=payload, headers={"Content-Type": "application/x-ndjson"}, timeout=30)
    if resp.status_code not in (200, 201):
        print(f"[ERROR] ES bulk write failed: {resp.status_code} {resp.text[:200]}", file=sys.stderr)
        sys.exit(1)

    result = resp.json()
    count = len(result.get("items", []))
    errors = sum(1 for item in result.get("items", []) if "error" in list(item.values())[0])
    print(f"[OK] {count} events indexed ({errors} errors)")


# ---------------------------------------------------------------------------
# CLI
# ---------------------------------------------------------------------------

def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Generate sample security events for dev/testing",
    )
    parser.add_argument(
        "--index", required=True, choices=list(INDEX_GENERATORS),
        help="Index type to generate events for",
    )
    parser.add_argument(
        "--count", type=int, default=10,
        help="Number of events to generate (default: 10)",
    )
    parser.add_argument(
        "--es-hosts", default="localhost:9200",
        help="Elasticsearch hosts (default: localhost:9200)",
    )
    parser.add_argument(
        "--dry-run", action="store_true",
        help="Print NDJSON to stdout instead of writing to ES",
    )
    args = parser.parse_args(argv)

    index_config = INDEX_GENERATORS[args.index]
    gen_func = index_config.get("gen")

    if gen_func is None:
        # Original indices — provide a generic generator
        print(
            f"[SKIP] {args.index} is an existing index without specific generator. "
            "Use the existing data pipeline to populate it.",
            file=sys.stderr,
        )
        return 0

    events = [gen_func() for _ in range(args.count)]

    if args.dry_run:
        for event in events:
            print(json.dumps(event, ensure_ascii=False))
    else:
        _bulk_write(events, args.index, args.es_hosts)

    return 0


if __name__ == "__main__":
    sys.exit(main())
