import logging
import re
from typing import Dict, List, Any, Callable
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from urllib.parse import unquote

logger = logging.getLogger(__name__)

THREAT_IPS: List[str] = [
    "10.0.0.1", "192.168.1.1",
]

SQLI_PATTERN = re.compile(
    r"(\bUNION\b.*\bSELECT\b|\bSELECT\b.*\bFROM\b|\bDROP\b\s+\bTABLE\b|"
    r"\bINSERT\b.*\bINTO\b|\bDELETE\b.*\bFROM\b|'.*?\bOR\b.*?=.*?\d|"
    r"--\s|/\*.*\*/)",
    re.IGNORECASE,
)

XSS_PATTERN = re.compile(
    r"(<script[^>]*>|javascript:|onerror\s*=|onload\s*=|"
    r"<img[^>]+onerror|alert\s*\(|&lt;script|%3Cscript)",
    re.IGNORECASE,
)

PATH_TRAVERSAL_PATTERN = re.compile(
    r"(\.\./|\.\.\\|%2e%2e%2f|%2e%2e%5c|\.\.%00)",
    re.IGNORECASE,
)

MALWARE_C2_DOMAINS: List[str] = [
    "malware.example.com", "c2.example.org",
]

SSH_BRUTEFORCE_ATTEMPTS: Dict[str, List[datetime]] = {}
SSH_WINDOW = timedelta(minutes=5)
SSH_THRESHOLD = 5


@dataclass
class ThreatMatch:
    rule_id: str
    rule_name: str
    severity: int
    evidence_fields: Dict[str, Any]
    description: str
    matched_at: str = field(default_factory=lambda: datetime.utcnow().isoformat() + "Z")


def _rule_known_threat_ip(log: Dict[str, Any]) -> List[ThreatMatch]:
    results: List[ThreatMatch] = []
    host = log.get("host", "")
    if host in THREAT_IPS:
        results.append(ThreatMatch(
            rule_id="T001",
            rule_name="Known Threat IP",
            severity=5,
            evidence_fields={"host": host},
            description=f"Connection from known threat IP: {host}",
        ))
    ip = log.get("normalized_fields", {}).get("src_ip", "")
    if ip and ip in THREAT_IPS:
        results.append(ThreatMatch(
            rule_id="T001",
            rule_name="Known Threat IP",
            severity=5,
            evidence_fields={"src_ip": ip},
            description=f"Traffic from known threat IP: {ip}",
        ))
    return results


def _rule_sql_injection(log: Dict[str, Any]) -> List[ThreatMatch]:
    results: List[ThreatMatch] = []

    def _check(text: str) -> bool:
        return bool(SQLI_PATTERN.search(text)) or bool(SQLI_PATTERN.search(unquote(text)))

    raw = log.get("raw_message", "")
    if _check(raw):
        results.append(ThreatMatch(
            rule_id="T002",
            rule_name="SQL Injection Attempt",
            severity=5,
            evidence_fields={"matched_in": "raw_message"},
            description="Detected SQL injection pattern in log message",
        ))
    for field_name, field_val in log.get("normalized_fields", {}).items():
        if isinstance(field_val, str) and _check(field_val):
            results.append(ThreatMatch(
                rule_id="T002",
                rule_name="SQL Injection Attempt",
                severity=5,
                evidence_fields={"field": field_name, "value": field_val[:200]},
                description=f"SQL injection pattern in field '{field_name}'",
            ))
    return results


def _rule_xss_attempt(log: Dict[str, Any]) -> List[ThreatMatch]:
    results: List[ThreatMatch] = []
    raw = log.get("raw_message", "")
    if XSS_PATTERN.search(raw):
        results.append(ThreatMatch(
            rule_id="T003",
            rule_name="XSS Attempt",
            severity=5,
            evidence_fields={"matched_in": "raw_message"},
            description="Detected XSS pattern in log message",
        ))
    for field_name, field_val in log.get("normalized_fields", {}).items():
        if isinstance(field_val, str) and XSS_PATTERN.search(field_val):
            results.append(ThreatMatch(
                rule_id="T003",
                rule_name="XSS Attempt",
                severity=5,
                evidence_fields={"field": field_name, "value": field_val[:200]},
                description=f"XSS pattern in field '{field_name}'",
            ))
    return results


def _rule_path_traversal(log: Dict[str, Any]) -> List[ThreatMatch]:
    results: List[ThreatMatch] = []
    raw = log.get("raw_message", "")
    if PATH_TRAVERSAL_PATTERN.search(raw):
        results.append(ThreatMatch(
            rule_id="T004",
            rule_name="Path Traversal Attempt",
            severity=4,
            evidence_fields={"matched_in": "raw_message"},
            description="Detected path traversal pattern",
        ))
    return results


def _rule_malware_c2(log: Dict[str, Any]) -> List[ThreatMatch]:
    results: List[ThreatMatch] = []
    raw = log.get("raw_message", "")
    for domain in MALWARE_C2_DOMAINS:
        if domain in raw.lower():
            results.append(ThreatMatch(
                rule_id="T005",
                rule_name="Malware C2 Communication",
                severity=5,
                evidence_fields={"domain": domain},
                description=f"Detected communication with known C2 server: {domain}",
            ))
    return results


def _rule_ssh_bruteforce(log: Dict[str, Any]) -> List[ThreatMatch]:
    results: List[ThreatMatch] = []
    source_type = log.get("source_type", "")
    raw = log.get("raw_message", "")
    if "ssh" not in source_type.lower() and "sshd" not in raw.lower():
        return results

    ip = log.get("host", "") or log.get("normalized_fields", {}).get("src_ip", "")
    if not ip:
        return results

    now = datetime.utcnow()
    if ip not in SSH_BRUTEFORCE_ATTEMPTS:
        SSH_BRUTEFORCE_ATTEMPTS[ip] = []
    SSH_BRUTEFORCE_ATTEMPTS[ip].append(now)
    SSH_BRUTEFORCE_ATTEMPTS[ip] = [
        t for t in SSH_BRUTEFORCE_ATTEMPTS[ip] if now - t <= SSH_WINDOW
    ]

    if len(SSH_BRUTEFORCE_ATTEMPTS[ip]) >= SSH_THRESHOLD:
        results.append(ThreatMatch(
            rule_id="T006",
            rule_name="SSH Brute Force",
            severity=4,
            evidence_fields={"src_ip": ip, "attempts": len(SSH_BRUTEFORCE_ATTEMPTS[ip])},
            description=f"SSH brute force detected from {ip}: {len(SSH_BRUTEFORCE_ATTEMPTS[ip])} attempts in 5 min",
        ))
    return results


BUILTIN_RULES: List[Callable[[Dict[str, Any]], List[ThreatMatch]]] = [
    _rule_known_threat_ip,
    _rule_sql_injection,
    _rule_xss_attempt,
    _rule_path_traversal,
    _rule_malware_c2,
    _rule_ssh_bruteforce,
]


def evaluate(log: Dict[str, Any]) -> List[ThreatMatch]:
    matches: List[ThreatMatch] = []
    for rule in BUILTIN_RULES:
        try:
            result = rule(log)
            if result:
                logger.info("Rule matched: %s (%s) severity=%d", result[0].rule_name, result[0].rule_id, result[0].severity)
            matches.extend(result)
        except Exception as e:
            logger.warning("Rule %s failed: %s", rule.__name__, e)
    matches.sort(key=lambda m: m.severity, reverse=True)
    logger.info("Threat evaluation: total_matches=%d", len(matches))
    return matches


def reset_state() -> None:
    count = len(SSH_BRUTEFORCE_ATTEMPTS)
    SSH_BRUTEFORCE_ATTEMPTS.clear()
    logger.info("SSH brute force state reset: cleared %d IPs", count)
