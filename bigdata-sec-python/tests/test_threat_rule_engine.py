import pytest
from bigdata_sec.rules.threat_rule_engine import evaluate, reset_state


@pytest.fixture(autouse=True)
def reset():
    reset_state()


class TestThreatRuleEngine:
    def test_known_threat_ip_match(self):
        log = {"host": "10.0.0.1", "source_type": "syslog", "raw_message": "connection from 10.0.0.1", "normalized_fields": {}}
        matches = evaluate(log)
        assert any(m.rule_id == "T001" for m in matches)
        assert all(m.severity == 5 for m in matches if m.rule_id == "T001")

    def test_sql_injection_detection(self):
        log = {"host": "web01", "source_type": "nginx", "raw_message": "GET /search?q=1%27%20OR%20%271%27%3D%271 HTTP/1.1", "normalized_fields": {}}
        matches = evaluate(log)
        assert any(m.rule_id == "T002" for m in matches)

    def test_xss_detection(self):
        log = {"host": "web01", "source_type": "nginx", "raw_message": "GET /?q=<script>alert(1)</script> HTTP/1.1", "normalized_fields": {}}
        matches = evaluate(log)
        assert any(m.rule_id == "T003" for m in matches)

    def test_path_traversal_detection(self):
        log = {"host": "web01", "source_type": "nginx", "raw_message": "GET /../../../etc/passwd HTTP/1.1", "normalized_fields": {}}
        matches = evaluate(log)
        assert any(m.rule_id == "T004" for m in matches)

    def test_malware_c2_detection(self):
        log = {"host": "bot01", "source_type": "syslog", "raw_message": "connecting to malware.example.com:443", "normalized_fields": {}}
        matches = evaluate(log)
        assert any(m.rule_id == "T005" for m in matches)

    def test_ssh_bruteforce_detection(self):
        from datetime import datetime
        from bigdata_sec.rules.threat_rule_engine import SSH_BRUTEFORCE_ATTEMPTS

        log_template = {"host": "10.0.0.5", "source_type": "syslog", "raw_message": "sshd: Failed password", "normalized_fields": {"src_ip": "10.0.0.5"}}
        for _ in range(6):
            evaluate(log_template)
        matches = evaluate(log_template)
        assert any(m.rule_id == "T006" for m in matches)

    def test_clean_log_no_match(self):
        log = {"host": "web01", "source_type": "syslog", "raw_message": "normal sshd login from 10.0.0.2", "normalized_fields": {}}
        matches = evaluate(log)
        assert len(matches) == 0

    def test_threats_sorted_by_severity(self):
        log = {"host": "10.0.0.1", "source_type": "nginx", "raw_message": "/../../../etc/passwd and <script>alert(1)</script>", "normalized_fields": {}}
        matches = evaluate(log)
        if len(matches) >= 2:
            for i in range(len(matches) - 1):
                assert matches[i].severity >= matches[i + 1].severity
