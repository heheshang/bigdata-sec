import pytest
from bigdata_sec.agent.structurizer import Structurizer


class TestStructurizer:
    def test_basic_structurize(self):
        s = Structurizer()
        raw = [
            {"timestamp": "2024-01-15T10:00:00Z", "host": "srv01",
             "event_type": "LOGIN_FAILED", "severity": "HIGH",
             "src_ip": "10.0.0.1", "user_name": "root"},
            {"timestamp": "2024-01-15T10:01:00Z", "host": "srv02",
             "event_type": "FILE_DELETE", "severity": "MEDIUM",
             "user_name": "admin"},
        ]
        result = s.structurize(task_id=1, index_type="host",
                                time_range=("2024-01-15T00:00:00Z", "2024-01-15T23:59:59Z"),
                                raw_events=raw)
        assert result.task_id == 1
        assert result.index_type == "host"
        assert result.total_events == 2
        assert len(result.events) == 2

    def test_dedup(self):
        s = Structurizer()
        raw = [
            {"timestamp": "2024-01-15T10:00:00Z", "host": "srv01", "event_type": "LOGIN"},
            {"timestamp": "2024-01-15T10:00:00Z", "host": "srv01", "event_type": "LOGIN"},
        ]
        result = s.structurize(task_id=1, index_type="host",
                                time_range=("", ""), raw_events=raw)
        assert result.total_events == 1

    def test_truncation_keeps_high_risk(self):
        s = Structurizer()
        raw = [
            {"timestamp": f"2024-01-15T10:{i:02d}:00Z", "host": f"srv{i:02d}",
             "event_type": "EVENT", "severity": "LOW"}
            for i in range(600)
        ]
        raw.insert(0, {"timestamp": "2024-01-15T10:00:00Z", "host": "critical-srv",
                        "event_type": "ATTACK", "severity": "CRITICAL"})
        result = s.structurize(task_id=1, index_type="host",
                                time_range=("", ""), raw_events=raw, max_events=500)
        assert result.total_events == 500
        assert result.events[0].risk_level == "CRITICAL"

    def test_truncation_stats(self):
        s = Structurizer()
        raw = [{"timestamp": "2024-01-15T10:00:00Z", "host": "srv01",
                 "event_type": "EVENT", "severity": "LOW"}] * 600
        result = s.structurize(task_id=1, index_type="host",
                                time_range=("", ""), raw_events=raw, max_events=500)
        stats = result.truncation_stats
        assert stats.total_received == 600
        assert stats.after_dedup == 1
        assert stats.after_truncation == 1
        assert stats.high_risk_lost == 0

    def test_empty_events(self):
        s = Structurizer()
        result = s.structurize(task_id=1, index_type="host",
                                time_range=("", ""), raw_events=[])
        assert result.total_events == 0
        assert len(result.events) == 0

    def test_mixed_risk_truncation(self):
        s = Structurizer()
        raw = []
        raw.append({"timestamp": "2024-01-15T10:00:00Z", "host": "srv01",
                     "event_type": "ATTACK", "severity": "CRITICAL"})
        raw.append({"timestamp": "2024-01-15T10:01:00Z", "host": "srv02",
                     "event_type": "BREACH", "severity": "HIGH"})
        for i in range(600):
            raw.append({"timestamp": f"2024-01-15T10:{i+2:02d}:00Z",
                         "host": "srv03", "event_type": "INFO", "severity": "LOW"})
        result = s.structurize(task_id=1, index_type="host",
                                time_range=("", ""), raw_events=raw, max_events=500)
        assert result.events[0].risk_level == "CRITICAL"
        assert result.events[1].risk_level == "HIGH"
        assert result.truncation_stats.high_risk_lost == 0