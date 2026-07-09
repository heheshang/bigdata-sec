import json
from datetime import datetime
from typing import Dict, Any, Optional
from bigdata_sec.report.templates.markdown_template import render


class ReportGenerator:
    def generate(self, analysis_result: dict, task_info: dict) -> dict:
        now = datetime.utcnow().isoformat() + "Z"
        report = {
            "title": f"Security Analysis Report — {task_info.get('task_name', 'Untitled')}",
            "generated_at": now,
            "task_id": task_info.get("task_id", 0),
            "summary": analysis_result.get("THREAT_SUMMARY", ""),
            "attack_chain": analysis_result.get("ATTACK_CHAIN", ""),
            "risk_assessment": analysis_result.get("RISK_ASSESSMENT", ""),
            "affected_assets": analysis_result.get("AFFECTED_ASSETS", ""),
            "evidence_count": task_info.get("evidence_count", 0),
            "recommendations": analysis_result.get("RECOMMENDATIONS", ""),
            "report_type": task_info.get("report_type", "standard"),
            "llm_fallback": analysis_result.get("fallback", False),
            "requires_manual_review": analysis_result.get("requires_manual_review", False),
        }
        return report

    def to_markdown(self, report: dict) -> str:
        return render(
            title=report["title"],
            generated_at=report["generated_at"],
            task_id=report["task_id"],
            summary=report["summary"],
            attack_chain=report["attack_chain"],
            risk_assessment=report["risk_assessment"],
            affected_assets=report["affected_assets"],
            evidence_count=report["evidence_count"],
            recommendations=report["recommendations"],
        )

    def to_json(self, report: dict) -> str:
        return json.dumps(report, indent=2, ensure_ascii=False)
