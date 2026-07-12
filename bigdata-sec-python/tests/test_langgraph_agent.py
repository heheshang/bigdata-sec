import json
import os
from unittest.mock import MagicMock, patch

from bigdata_sec.agent.langgraph_agent import (
    LangGraphAgent,
    _build_llm,
    _format_events,
    _format_task_info,
    _parse_json,
    _parse_sections,
)


class TestFormatEvents:
    def test_format_dict_events(self):
        events = [
            {"timestamp": "2026-01-01T00:00:00Z", "device_id": "srv01",
             "event_type": "LOGIN", "risk_level": "HIGH",
             "src_ip": "10.0.0.1", "dst_ip": "", "user_name": "root"},
        ]
        result = _format_events(events, 1)
        assert "[2026-01-01T00:00:00Z]" in result
        assert "srv01" in result
        assert "LOGIN" in result
        assert "10.0.0.1" in result

    def test_truncation_note(self):
        events = [{"timestamp": f"T{i}", "device_id": f"d{i}",
                    "event_type": "T", "risk_level": "LOW"} for i in range(60)]
        result = _format_events(events, 60)
        assert "Only 50 of 60" in result

    def test_no_truncation(self):
        events = [{"timestamp": "T", "device_id": "d1",
                    "event_type": "T", "risk_level": "LOW"}]
        result = _format_events(events, 1)
        assert "NOTE:" not in result


class TestFormatTaskInfo:
    def test_basic(self):
        si = {
            "task_id": 42,
            "index_type": "firewall",
            "time_range": ("A", "B"),
            "total_events": 100,
        }
        result = _format_task_info(si)
        assert "Task ID: 42" in result
        assert "firewall" in result
        assert "A to B" in result
        assert "100" in result

    def test_defaults(self):
        result = _format_task_info({})
        assert "Task ID: ?" in result


class TestParseSections:
    def test_parse_all_sections(self):
        text = """THREAT_SUMMARY: Multiple threats detected.
ATTACK_CHAIN: Initial access via phishing.
RISK_ASSESSMENT: HIGH
AFFECTED_ASSETS: srv01, srv02
RECOMMENDATIONS: Block and investigate."""
        result = _parse_sections(text)
        assert result["THREAT_SUMMARY"] == "Multiple threats detected."
        assert result["ATTACK_CHAIN"] == "Initial access via phishing."
        assert result["RISK_ASSESSMENT"] == "HIGH"
        assert result["AFFECTED_ASSETS"] == "srv01, srv02"

    def test_parse_partial(self):
        text = "THREAT_SUMMARY: Found something."
        result = _parse_sections(text)
        assert result["THREAT_SUMMARY"] == "Found something."
        assert len(result) == 1

    def test_parse_empty(self):
        result = _parse_sections("No sections here")
        assert result == {}

    def test_parse_multiline(self):
        text = """THREAT_SUMMARY: Multiple failed logins from 10.0.0.1.
Also detected port scanning on port 443.
RISK_ASSESSMENT: HIGH"""
        result = _parse_sections(text)
        assert "THREAT_SUMMARY" in result
        assert "port scanning" in result["THREAT_SUMMARY"]


class TestParseJson:
    def test_parse_valid_json(self):
        text = '{"THREAT_SUMMARY": "Threat", "ATTACK_CHAIN": "Chain", "RISK_ASSESSMENT": "High", "AFFECTED_ASSETS": "srv01", "RECOMMENDATIONS": "Fix it"}'
        result = _parse_json(text)
        assert result is not None
        assert result["THREAT_SUMMARY"] == "Threat"

    def test_parse_json_with_code_fence(self):
        text = '```json\n{"THREAT_SUMMARY": "Test"}\n```'
        result = _parse_json(text)
        assert result is not None
        assert result["THREAT_SUMMARY"] == "Test"

    def test_parse_json_embedded(self):
        text = 'Some text before\n{"THREAT_SUMMARY": "Embedded"}\nand after'
        result = _parse_json(text)
        assert result is not None
        assert result["THREAT_SUMMARY"] == "Embedded"

    def test_parse_invalid(self):
        result = _parse_json("Not json at all")
        assert result is None


class TestBuildLLM:
    def test_returns_none_when_no_key(self):
        with patch.dict(os.environ, {}, clear=True):
            llm = _build_llm()
            assert llm is None

    def test_uses_llm_api_key(self):
        with patch.dict(os.environ, {"LLM_API_KEY": "sk-test"}):
            llm = _build_llm()
            assert llm is not None


class TestLangGraphAgent:
    def _make_structured_input(self):
        return {
            "task_id": 1,
            "index_type": "host",
            "time_range": ("A", "B"),
            "total_events": 2,
            "events": [
                {"timestamp": "T1", "device_id": "srv01",
                 "event_type": "LOGIN", "risk_level": "HIGH",
                 "src_ip": "10.0.0.1", "dst_ip": "", "user_name": "root"},
                {"timestamp": "T2", "device_id": "srv01",
                 "event_type": "EXEC", "risk_level": "CRITICAL",
                 "src_ip": "10.0.0.1", "dst_ip": "10.0.0.2", "user_name": "root"},
            ],
        }

    def test_full_graph_success(self):
        mock_instance = MagicMock()
        mock_instance.invoke.side_effect = [
            MagicMock(content="THREAT_SUMMARY: Test threat\nATTACK_CHAIN: Test chain"),
            MagicMock(content="RISK_ASSESSMENT: HIGH\nAFFECTED_ASSETS: srv01"),
            MagicMock(content=json.dumps({
                "THREAT_SUMMARY": "Test threat",
                "ATTACK_CHAIN": "Test chain",
                "RISK_ASSESSMENT": "HIGH",
                "AFFECTED_ASSETS": "srv01",
                "RECOMMENDATIONS": "Fix it",
            })),
        ]

        with patch.dict(os.environ, {"LLM_API_KEY": "sk-test"}):
            with patch("bigdata_sec.agent.langgraph_agent.ChatOpenAI", return_value=mock_instance):
                agent = LangGraphAgent()
                result = agent.analyze(self._make_structured_input())

        assert result is not None
        assert result["THREAT_SUMMARY"] == "Test threat"
        assert result["ATTACK_CHAIN"] == "Test chain"
        assert result["RISK_ASSESSMENT"] == "HIGH"
        assert result["AFFECTED_ASSETS"] == "srv01"
        assert result["RECOMMENDATIONS"] == "Fix it"

    def test_graph_returns_none_when_no_api_key(self):
        with patch.dict(os.environ, {}, clear=True):
            agent = LangGraphAgent()
            result = agent.analyze(self._make_structured_input())
        assert result is None

    def test_graph_returns_none_on_llm_failure(self):
        mock_instance = MagicMock()
        mock_instance.invoke.side_effect = Exception("API error")

        with patch.dict(os.environ, {"LLM_API_KEY": "sk-test"}):
            with patch("bigdata_sec.agent.langgraph_agent.ChatOpenAI", return_value=mock_instance):
                agent = LangGraphAgent()
                result = agent.analyze(self._make_structured_input())

        assert result is None

    def test_graph_section_fallback(self):
        """When report_writer doesn't produce JSON, fall back to sections."""
        mock_instance = MagicMock()
        mock_instance.invoke.side_effect = [
            MagicMock(content="THREAT_SUMMARY: T\nATTACK_CHAIN: C"),
            MagicMock(content="RISK_ASSESSMENT: M\nAFFECTED_ASSETS: A"),
            MagicMock(content="THREAT_SUMMARY: T\nATTACK_CHAIN: C\nRISK_ASSESSMENT: M\nAFFECTED_ASSETS: A\nRECOMMENDATIONS: R"),
        ]

        with patch.dict(os.environ, {"LLM_API_KEY": "sk-test"}):
            with patch("bigdata_sec.agent.langgraph_agent.ChatOpenAI", return_value=mock_instance):
                agent = LangGraphAgent()
                result = agent.analyze(self._make_structured_input())

        assert result is not None
        assert len(result) >= 3
