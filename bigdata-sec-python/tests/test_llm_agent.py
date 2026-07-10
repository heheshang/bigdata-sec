import pytest
from bigdata_sec.agent.llm_agent import LLMAgent
from bigdata_sec.agent.analyzer import AnalysisResultChecker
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

    def test_requires_review_case_insensitive(self):
        checker = AnalysisResultChecker()
        assert checker.requires_review({"RISK_ASSESSMENT": "critical: Ransomware"})
        assert not checker.requires_review({"RISK_ASSESSMENT": "Low: Nothing"})


class TestLLMAgentParse:
    def test_parse_response_sections(self):
        agent = LLMAgent(api_key="test")
        text = """THREAT_SUMMARY: Multiple failed login attempts detected.
ATTACK_CHAIN: Brute force from 10.0.0.1 against srv01.
RISK_ASSESSMENT: HIGH: Brute force attack in progress.
AFFECTED_ASSETS: srv01, srv02
RECOMMENDATIONS: Block IP, enable 2FA."""
        result = agent._parse_response(text)
        assert result.get("THREAT_SUMMARY") == "Multiple failed login attempts detected."
        assert result.get("ATTACK_CHAIN") == "Brute force from 10.0.0.1 against srv01."
        assert result.get("RISK_ASSESSMENT") == "HIGH: Brute force attack in progress."

    def test_parse_response_empty(self):
        agent = LLMAgent(api_key="test")
        result = agent._parse_response("No sections here")
        assert result == {}

    def test_parse_response_multiline(self):
        """Sections with multi-line content spanning paragraphs."""
        agent = LLMAgent(api_key="test")
        text = """THREAT_SUMMARY: Multiple failed login attempts from 10.0.0.1.
Also detected port scanning activity.
RISK_ASSESSMENT: HIGH"""
        result = agent._parse_response(text)
        assert "THREAT_SUMMARY" in result
        assert "Multiple failed login attempts" in result["THREAT_SUMMARY"]
        assert "port scanning" in result["THREAT_SUMMARY"]
        assert "RISK_ASSESSMENT" in result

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
