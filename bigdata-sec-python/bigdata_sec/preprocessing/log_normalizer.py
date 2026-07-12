import json
import logging
import re
from datetime import datetime
from typing import Dict, Any

logger = logging.getLogger(__name__)

SYSLOG_PATTERN = re.compile(
    r'(?:<(\d+)>)?'
    r'([A-Z][a-z]{2}\s+\d+\s+\d{2}:\d{2}:\d{2})\s+'
    r'(\S+)\s+'
    r'(\S+?)(?:\[(\d+)\])?:\s*(.*)'
)

NGINX_PATTERN = re.compile(
    r'(\S+)\s+-\s+(\S+)\s+\[([^\]]+)\]\s+'
    r'"([^"]+)"\s+(\d+)\s+(\d+)\s+'
    r'"([^"]*)"\s+"([^"]*)"'
)

SEVERITY_MAP = {
    'CRITICAL': 5, 'ERROR': 4, 'WARNING': 3, 'INFO': 2, 'DEBUG': 1, 'TRACE': 0,
}


def normalize_log(raw_message: str, source_type: str = "unknown") -> Dict[str, Any]:
    normalized: Dict[str, Any] = {
        "timestamp": datetime.utcnow().isoformat() + "Z",
        "source_type": source_type,
        "host": "unknown",
        "raw_message": raw_message[:10000],
        "normalized_fields": {},
        "severity": 2,
    }

    if source_type == "json" or (source_type == "unknown" and raw_message.strip().startswith("{")):
        if source_type == "unknown":
            normalized["source_type"] = "json"
        return _normalize_json(raw_message, normalized)

    normalizer = NORMALIZERS.get(source_type)
    if normalizer:
        return normalizer(raw_message, normalized)

    normalized["severity"] = 2
    return normalized


def _normalize_json(raw: str, base: Dict[str, Any]) -> Dict[str, Any]:
    try:
        data = json.loads(raw)
        base["normalized_fields"] = _flatten(data)
        ts = data.get("timestamp") or data.get("time") or data.get("@timestamp") or base["timestamp"]
        base["timestamp"] = ts
        base["host"] = data.get("host") or data.get("hostname") or base["host"]
        sev = data.get("severity") or data.get("level") or "INFO"
        base["severity"] = SEVERITY_MAP.get(sev.upper(), 2)
    except json.JSONDecodeError:
        logger.warning("JSON parse failed for source_type=%s: %s", base.get("source_type"), raw[:200])
        base["normalized_fields"] = {"_parse_error": "invalid JSON"}
    return base


def _normalize_syslog(raw: str, base: Dict[str, Any]) -> Dict[str, Any]:
    m = SYSLOG_PATTERN.match(raw.strip())
    if m:
        pri, timestamp, host, app, pid, msg = m.groups()
        base["timestamp"] = _parse_syslog_timestamp(timestamp)
        base["host"] = host
        base["normalized_fields"] = {
            "application": app,
            "pid": pid,
            "priority": pri,
            "message": msg,
        }
        base["severity"] = 3
    else:
        logger.warning("Syslog parse failed for: %s", raw[:200])
    return base


def _normalize_nginx(raw: str, base: Dict[str, Any]) -> Dict[str, Any]:
    m = NGINX_PATTERN.match(raw.strip())
    if m:
        ip, user, ts, request, status, size, referer, ua = m.groups()
        base["host"] = ip
        base["normalized_fields"] = {
            "remote_user": user,
            "request": request,
            "status": int(status) if status.isdigit() else 0,
            "body_bytes": int(size) if size.isdigit() else 0,
            "referer": referer,
            "user_agent": ua,
        }
        code = base["normalized_fields"]["status"]
        base["severity"] = 4 if code >= 500 else 3 if code >= 400 else 2
    else:
        logger.warning("Nginx parse failed for: %s", raw[:200])
    return base


def _normalize_unknown(raw: str, base: Dict[str, Any]) -> Dict[str, Any]:
    return base


NORMALIZERS = {
    "syslog": _normalize_syslog,
    "nginx": _normalize_nginx,
    "unknown": _normalize_unknown,
}


def _flatten(data: Any, prefix: str = "") -> Dict[str, Any]:
    items: Dict[str, Any] = {}
    if isinstance(data, dict):
        for k, v in data.items():
            key = f"{prefix}.{k}" if prefix else k
            if isinstance(v, (dict, list)):
                items.update(_flatten(v, key))
            else:
                items[key] = v
    elif isinstance(data, list):
        for i, v in enumerate(data):
            key = f"{prefix}[{i}]"
            if isinstance(v, (dict, list)):
                items.update(_flatten(v, key))
            else:
                items[key] = v
    return items


def _parse_syslog_timestamp(ts: str) -> str:
    try:
        dt = datetime.strptime(ts, "%b %d %H:%M:%S")
        return dt.replace(year=datetime.utcnow().year).isoformat() + "Z"
    except ValueError:
        return datetime.utcnow().isoformat() + "Z"
