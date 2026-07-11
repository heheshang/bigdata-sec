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
            "cross_index_evidence_chain": [],
        }
        md = gen.to_markdown(report)
        assert "# Test Report" in md
        assert "**Task ID:** 1" in md
        assert "Threat found" in md
        assert "Fix it" in md
        assert "100" in md
        # Cross-index section should be absent when chain is empty
        assert "跨索引证据链" not in md

    def test_to_markdown_with_cross_index_chain(self):
        gen = ReportGenerator()
        report = {
            "title": "Cross-Index Report",
            "generated_at": "2024-01-15T12:00:00Z",
            "task_id": 2,
            "summary": "Cross-index threat detected",
            "attack_chain": "A -> B -> C",
            "risk_assessment": "CRITICAL",
            "affected_assets": "srv01, fw01",
            "evidence_count": 250,
            "recommendations": "Block and investigate",
            "cross_index_evidence_chain": [
                {
                    "entity": "10.1.2.3",
                    "indices": ["sec-host-*", "sec-network-*"],
                    "event_count": 12,
                    "correlation": "同一IP在主机和网络索引中同时出现",
                },
                {
                    "entity": "srv01",
                    "indices": ["sec-app-*"],
                    "event_count": 5,
                    "correlation": "仅在应用索引中出现",
                },
            ],
        }
        md = gen.to_markdown(report)
        assert "# Cross-Index Report" in md
        assert "跨索引证据链" in md
        assert "10.1.2.3" in md
        assert "sec-host-*" in md
        assert "sec-network-*" in md
        assert "srv01" in md
        assert "sec-app-*" in md

    def test_to_json(self):
        gen = ReportGenerator()
        report = {"title": "Test", "task_id": 1}
        js = gen.to_json(report)
        assert '"title"' in js
        assert '"task_id"' in js

    def test_build_report_with_bundles(self):
        gen = ReportGenerator()
        bundles = [
            {
                "entity": {"type": "ip", "value": "10.1.2.3"},
                "source_index": "sec-host-*",
                "statistics": {"event_count": 10},
                "timeline": [{"ts": "2026-07-10T10:00:00Z", "event_type": "LOGIN"}],
            },
            {
                "entity": {"type": "ip", "value": "10.1.2.3"},
                "source_index": "sec-network-*",
                "statistics": {"event_count": 5},
                "timeline": [{"ts": "2026-07-10T10:01:00Z", "event_type": "CONNECT"}],
            },
            {
                "entity": {"type": "hostname", "value": "srv01"},
                "source_index": "sec-app-*",
                "statistics": {"event_count": 3},
                "timeline": [{"ts": "2026-07-10T10:02:00Z", "event_type": "HTTP"}],
            },
        ]
        task_info = {"task_id": 42, "task_name": "Hunt-001"}

        report = gen.build_report(bundles, task_info)

        assert report["title"] == "Security Analysis Report — Hunt-001"
        assert report["task_id"] == 42
        assert "cross_index_evidence_chain" in report
        assert len(report["cross_index_evidence_chain"]) == 2

        # Sorted by event_count descending (15 before 3)
        assert report["cross_index_evidence_chain"][0]["entity"] == "10.1.2.3"
        assert report["cross_index_evidence_chain"][0]["indices"] == [
            "sec-host-*", "sec-network-*"
        ]
        assert report["cross_index_evidence_chain"][0]["event_count"] == 15

        assert report["cross_index_evidence_chain"][1]["entity"] == "srv01"
        assert report["cross_index_evidence_chain"][1]["indices"] == ["sec-app-*"]
        assert report["cross_index_evidence_chain"][1]["event_count"] == 3

        # evidence_count should be derived from bundles
        assert report["evidence_count"] == 18

    def test_build_report_no_bundles(self):
        gen = ReportGenerator()
        report = gen.build_report([], {"task_id": 1, "task_name": "Empty"})
        assert report["cross_index_evidence_chain"] == []
        assert report["evidence_count"] == 0
        assert report["high_risk_entities"] == []

    def test_high_risk_entities_multi_index_first(self):
        gen = ReportGenerator()
        cross_chain = [
            {"entity": "10.0.0.1", "indices": ["idx-a", "idx-b"], "event_count": 20, "correlation": ""},
            {"entity": "10.0.0.2", "indices": ["idx-a"], "event_count": 50, "correlation": ""},
            {"entity": "srv01", "indices": ["idx-a", "idx-b", "idx-c"], "event_count": 10, "correlation": ""},
            {"entity": "user1", "indices": ["idx-a"], "event_count": 5, "correlation": ""},
        ]
        result = gen._extract_high_risk_entities(cross_chain, top_n=5)
        assert len(result) == 4
        assert result[0]["value"] == "10.0.0.1"
        assert result[1]["value"] == "srv01"
        assert result[2]["value"] == "10.0.0.2"
        assert result[3]["value"] == "user1"
        assert result[0]["type"] == "ip"
        assert result[1]["type"] == "unknown"
        assert result[0]["indices_seen"] == ["idx-a", "idx-b"]

    def test_high_risk_entities_top_n(self):
        gen = ReportGenerator()
        cross_chain = [
            {"entity": "10.0.0.1", "indices": ["idx-a", "idx-b"], "event_count": 20, "correlation": ""},
            {"entity": "10.0.0.2", "indices": ["idx-a", "idx-b"], "event_count": 15, "correlation": ""},
            {"entity": "10.0.0.3", "indices": ["idx-a"], "event_count": 10, "correlation": ""},
        ]
        result = gen._extract_high_risk_entities(cross_chain, top_n=2)
        assert len(result) == 2
        assert result[0]["value"] == "10.0.0.1"
        assert result[1]["value"] == "10.0.0.2"

    def test_high_risk_entities_empty(self):
        gen = ReportGenerator()
        result = gen._extract_high_risk_entities([], top_n=5)
        assert result == []

    def test_build_report_includes_high_risk_entities(self):
        gen = ReportGenerator()
        bundles = [
            {
                "entity": {"type": "ip", "value": "10.1.2.3"},
                "source_index": "sec-host-*",
                "statistics": {"event_count": 10},
                "timeline": [{"ts": "2026-07-10T10:00:00Z", "event_type": "LOGIN"}],
            },
            {
                "entity": {"type": "ip", "value": "10.1.2.3"},
                "source_index": "sec-network-*",
                "statistics": {"event_count": 5},
                "timeline": [{"ts": "2026-07-10T10:01:00Z", "event_type": "CONNECT"}],
            },
            {
                "entity": {"type": "hostname", "value": "srv01"},
                "source_index": "sec-app-*",
                "statistics": {"event_count": 3},
                "timeline": [{"ts": "2026-07-10T10:02:00Z", "event_type": "HTTP"}],
            },
        ]
        task_info = {"task_id": 42, "task_name": "Hunt-001"}
        report = gen.build_report(bundles, task_info)
        assert "high_risk_entities" in report
        assert len(report["high_risk_entities"]) == 2
        assert report["high_risk_entities"][0]["value"] == "10.1.2.3"
        assert report["high_risk_entities"][0]["event_count"] == 15
        assert report["high_risk_entities"][0]["indices_seen"] == ["sec-host-*", "sec-network-*"]
        assert report["high_risk_entities"][1]["value"] == "srv01"
        assert report["high_risk_entities"][1]["event_count"] == 3
