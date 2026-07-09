import logging
from typing import List, Dict, Optional
from bigdata_sec.agent.models import SecurityEvent, TruncationStats, StructuredInput

logger = logging.getLogger(__name__)


class Structurizer:
    MAX_EVENTS_PER_BATCH = 500

    def structurize(
        self,
        task_id: int,
        index_type: str,
        time_range: tuple,
        raw_events: List[Dict],
        max_events: int = MAX_EVENTS_PER_BATCH,
    ) -> StructuredInput:
        events = [self._parse(e) for e in raw_events]

        seen = set()
        unique = []
        for e in events:
            key = (e.timestamp, e.device_id, e.event_type)
            if key not in seen:
                seen.add(key)
                unique.append(e)

        by_risk = {"CRITICAL": 0, "HIGH": 0, "MEDIUM": 0, "LOW": 0}
        for e in unique:
            rl = e.risk_level or "LOW"
            if rl in by_risk:
                by_risk[rl] += 1

        risk_order = {"CRITICAL": 0, "HIGH": 1, "MEDIUM": 2, "LOW": 3}
        unique.sort(key=lambda e: risk_order.get(e.risk_level, 99))
        truncated = unique[:max_events]

        high_before = by_risk.get("CRITICAL", 0) + by_risk.get("HIGH", 0)
        high_after = sum(1 for t in truncated if t.risk_level in ("CRITICAL", "HIGH"))
        high_risk_lost = max(0, high_before - high_after)

        stats = TruncationStats(
            total_received=len(raw_events),
            after_dedup=len(unique),
            by_risk=by_risk,
            after_truncation=len(truncated),
            high_risk_lost=high_risk_lost,
        )

        if high_risk_lost > 0:
            logger.warning(
                f"[D11] Dropped {high_risk_lost} CRITICAL/HIGH events "
                f"due to truncation (received={len(raw_events)}, "
                f"deduped={len(unique)}, kept={len(truncated)})"
            )

        return StructuredInput(
            task_id=task_id,
            index_type=index_type,
            time_range=time_range,
            total_events=len(truncated),
            events=truncated,
            truncation_stats=stats,
        )

    def _parse(self, raw: Dict) -> SecurityEvent:
        return SecurityEvent(
            timestamp=raw.get("timestamp") or raw.get("@timestamp", ""),
            device_id=raw.get("device_id") or raw.get("host", ""),
            event_type=raw.get("event_type") or raw.get("action", "unknown"),
            risk_level=raw.get("risk_level") or raw.get("severity", "LOW"),
            src_ip=raw.get("src_ip"),
            dst_ip=raw.get("dst_ip"),
            user_name=raw.get("user_name"),
            raw_fields={k: v for k, v in raw.items() if k not in (
                "timestamp", "@timestamp", "device_id", "host",
                "event_type", "action", "risk_level", "severity",
                "src_ip", "dst_ip", "user_name")},
        )