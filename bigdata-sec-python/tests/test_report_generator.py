import pytest
from bigdata_sec.report.report_generator import ReportGenerator


class TestReportGenerator:
    def test_generate_basic_report(self):
        gen = ReportGenerator()
        analysis = {
            "THREAT_SUMMARY": "Multiple brute force attempts detected",
            "ATTACK_CHAIN": "10.0.0.1 -> srv01:22 (SSH)",
            "RISK_ASSESSMENT": "HIGH: SSH brute force",
            "AFFECTED_ASSETS": "srv01, srv02",
            "RECOMMENDATIONS": "Block IP, enable 2FA",
        }
        task = {"task_id": 1, "task_name": "SSH Scan", "evidence_count": 150}
        report = gen.generate(analysis, task)
        assert report["title"] == "Security Analysis Report — SSH Scan"
        assert report["summary"] == "Multiple brute force attempts detected"
        assert report["task_id"] == 1
        assert report["evidence_count"] == 150

    def test_generate_fallback_report(self):
        gen = ReportGenerator()
        analysis = {"error": "LLM unavailable", "fallback": True, "requires_manual_review": True}
        task = {"task_id": 2, "task_name": "Network Scan", "evidence_count": 50}
        report = gen.generate(analysis, task)
        assert report["llm_fallback"] is True
        assert report["requires_manual_review"] is True

    def test_generate_empty_analysis(self):
        gen = ReportGenerator()
        analysis = {}
        task = {"task_id": 3, "task_name": "Empty", "evidence_count": 0}
        report = gen.generate(analysis, task)
        assert report["summary"] == ""
        assert report["evidence_count"] == 0

    def test_to_markdown(self):
        gen = ReportGenerator()
        report = {
            "title": "Test Report",
            "generated_at": "2024-01-15T12:00:00Z",
            "task_id": 1,
            "summary": "Threat found",
            "attack_chain": "A -> B",
            "risk_assessment": "HIGH",
            "affected_assets": "srv01",
            "evidence_count": 100,
            "recommendations": "Fix it",
        }
        md = gen.to_markdown(report)
        assert "# Test Report" in md
        assert "**Task ID:** 1" in md
        assert "Threat found" in md
        assert "Fix it" in md
        assert "100" in md

    def test_to_json(self):
        gen = ReportGenerator()
        report = {"title": "Test", "task_id": 1}
        js = gen.to_json(report)
        assert '"title"' in js
        assert '"task_id"' in js
