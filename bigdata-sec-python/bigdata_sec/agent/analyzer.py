import logging
from typing import Dict, List
from bigdata_sec.agent.models import SecurityEvent

logger = logging.getLogger(__name__)


class CrossIndexCorrelator:
    def correlate(self, events_by_index: Dict[str, List[SecurityEvent]]) -> dict:
        correlations = {
            "by_ip": {},
            "by_user": {},
            "timeline": [],
        }
        all_events = []
        for idx, events in events_by_index.items():
            for e in events:
                all_events.append((idx, e))
                if e.src_ip:
                    correlations["by_ip"].setdefault(e.src_ip, []).append({
                        "index": idx, "timestamp": e.timestamp,
                        "event_type": e.event_type,
                    })
                if e.user_name:
                    correlations["by_user"].setdefault(e.user_name, []).append({
                        "index": idx, "timestamp": e.timestamp,
                        "event_type": e.event_type,
                    })
        all_events.sort(key=lambda x: x[1].timestamp)
        correlations["timeline"] = [
            {"index": idx, "timestamp": e.timestamp,
             "device": e.device_id, "event": e.event_type,
             "risk": e.risk_level}
            for idx, e in all_events
        ]
        return correlations


class AnalysisResultChecker:
    def requires_review(self, analysis_result: dict) -> bool:
        if analysis_result.get("fallback"):
            return True
        risk = analysis_result.get("RISK_ASSESSMENT", "")
        if "CRITICAL" in risk.upper():
            return True
        return False

    def get_task_state(self, analysis_result: dict) -> str:
        if self.requires_review(analysis_result):
            return "PENDING_MANUAL_REVIEW"
        return "SUCCESS"
