import pytest
from bigdata_sec.agent.llm_agent import LLMAgent
from bigdata_sec.agent.analyzer import CrossIndexCorrelator, AnalysisResultChecker
from bigdata_sec.agent.models import SecurityEvent, StructuredInput


class TestAnalysisResultChecker:
    def test_requires_review_on_fallback(self):
        checker = AnalysisResultChecker()
        assert checker.requires_review({"fallback": True})

    def test_requires_review_on_critical(self):
        checker = AnalysisResultChecker()
        result = {"RISK_ASSESSMENT": "CRITICAL: Ransomware detected on srv01"}
        assert checker.requires_review(result)

    def test_no_review_for_normal(self):
        checker = AnalysisResultChecker()
        result = {"RISK_ASSESSMENT": "MEDIUM: Suspicious login attempts"}
        assert not checker.requires_review(result)

    def test_get_task_state_pending_review(self):
        checker = AnalysisResultChecker()
        assert checker.get_task_state({"fallback": True}) == "PENDING_MANUAL_REVIEW"
        assert checker.get_task_state({"RISK_ASSESSMENT": "CRITICAL"}) == "PENDING_MANUAL_REVIEW"

    def test_get_task_state_success(self):
        checker = AnalysisResultChecker()
        assert checker.get_task_state({"RISK_ASSESSMENT": "LOW: Nothing"}) == "SUCCESS"


class TestCrossIndexCorrelator:
    def test_correlate_by_ip(self):
        correlator = CrossIndexCorrelator()
        events = {
            "host": [
                SecurityEvent("2024-01-15T10:00:00Z", "srv01", "LOGIN", "MEDIUM",
                              "10.0.0.1", None, "admin"),
            ],
            "network": [
                SecurityEvent("2024-01-15T10:01:00Z", "fw01", "PORT_SCAN", "HIGH",
                              "10.0.0.1", "192.168.1.1", None),
            ],
        }
        result = correlator.correlate(events)
        assert "10.0.0.1" in result["by_ip"]
        assert len(result["by_ip"]["10.0.0.1"]) == 2

    def test_timeline_sorted(self):
        correlator = CrossIndexCorrelator()
        events = {
            "host": [
                SecurityEvent("2024-01-15T10:05:00Z", "srv01", "EVENT", "LOW",
                              None, None, None),
                SecurityEvent("2024-01-15T10:01:00Z", "srv02", "EVENT", "LOW",
                              None, None, None),
            ],
        }
        result = correlator.correlate(events)
        assert result["timeline"][0]["timestamp"] == "2024-01-15T10:01:00Z"
        assert result["timeline"][1]["timestamp"] == "2024-01-15T10:05:00Z"

    def test_empty_input(self):
        correlator = CrossIndexCorrelator()
        result = correlator.correlate({})
        assert result["by_ip"] == {}
        assert result["by_user"] == {}
        assert result["timeline"] == []


class TestLLMAgentParse:
    def test_parse_response_sections(self):
        agent = LLMAgent(api_key="test")
        text = """Here is my analysis:

1. THREAT_SUMMARY
Multiple failed login attempts detected.

2. ATTACK_CHAIN
Brute force from 10.0.0.1 against srv01.

3. RISK_ASSESSMENT
HIGH: Brute force attack in progress.

4. AFFECTED_ASSETS
srv01, srv02

5. RECOMMENDATIONS
Block IP, enable 2FA."""
        result = agent._parse_response(text)
        assert "THREAT_SUMMARY" in result
        assert "ATTACK_CHAIN" in result
        assert "RISK_ASSESSMENT" in result

    def test_parse_response_empty(self):
        agent = LLMAgent(api_key="test")
        result = agent._parse_response("No sections here")
        assert result == {}

    def test_build_prompt(self):
        agent = LLMAgent(api_key="test")
        si = StructuredInput(
            task_id=1,
            index_type="host",
            time_range=("2024-01-15T00:00:00Z", "2024-01-15T23:59:59Z"),
            total_events=1,
            events=[SecurityEvent("2024-01-15T10:00:00Z", "srv01", "LOGIN",
                                   "HIGH", "10.0.0.1", None, "root")],
        )
        prompt = agent._build_prompt(si)
        assert "Task ID: 1" in prompt
        assert "Index Type: host" in prompt
        assert "srv01" in prompt
        assert "LOGIN" in prompt
