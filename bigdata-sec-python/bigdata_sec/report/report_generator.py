import json
import logging
from datetime import datetime
from typing import List, Optional

from bigdata_sec.report.templates.markdown_template import render

logger = logging.getLogger(__name__)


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
            "cross_index_evidence_chain": [],
        }
        return report

    def build_report(
        self,
        bundles: list,
        task_info: dict,
        analysis_result: Optional[dict] = None,
    ) -> dict:
        """Build a complete report with cross-index evidence chain from agent bundles.

        Args:
            bundles: List of agent-bundle dicts (Schema: bundle_id, entity,
                     source_index, timeline, statistics, ...).
            task_info: Task metadata dict (task_id, task_name, ...).
            analysis_result: Optional LLM analysis dict. If None, defaults to
                             empty (fallback).

        Returns:
            Report dict including cross_index_evidence_chain.
        """
        if analysis_result is None:
            analysis_result = {}

        report = self.generate(analysis_result, task_info)

        cross_chain = self._build_cross_index_chain(bundles)
        report["cross_index_evidence_chain"] = cross_chain
        report["high_risk_entities"] = self._extract_high_risk_entities(cross_chain)

        # Derive evidence count from bundles if not explicit in task_info
        if "evidence_count" not in task_info and bundles:
            total = sum(
                b.get("statistics", {}).get("event_count", len(b.get("timeline", [])))
                for b in bundles
            )
            report["evidence_count"] = total

        logger.info("Report built: task_id=%s title=%s evidence_count=%s",
                    report.get("task_id"), report.get("title"), report.get("evidence_count"))
        return report

    def _build_cross_index_chain(self, bundles: list) -> List[dict]:
        """Build cross-index evidence chain from agent bundles.

        Groups timeline events by entity, collects unique source indices
        per entity, and returns a sorted list of cross-index correlation entries.

        Args:
            bundles: List of agent-bundle dicts with structure:
                     {
                       "entity": {"type": "ip|hostname|user", "value": "..."},
                       "source_index": "sec-host-*",
                       "statistics": {"event_count": ...},
                       "timeline": [...],
                       ...
                     }

        Returns:
            List[dict]: Each entry has entity, indices, event_count, correlation.
                        Sorted by event_count descending.
        """
        entity_map = {}

        for bundle in bundles:
            entity = bundle.get("entity", {})
            entity_value = entity.get("value", "unknown")
            entity_type = entity.get("type", "unknown")
            source_index = bundle.get("source_index", "unknown")
            timeline = bundle.get("timeline", [])
            stats = bundle.get("statistics", {})

            if entity_value not in entity_map:
                entity_map[entity_value] = {
                    "indices": set(),
                    "event_count": 0,
                    "entity_type": entity_type,
                }

            entity_map[entity_value]["indices"].add(source_index)
            entity_map[entity_value]["event_count"] += stats.get(
                "event_count", len(timeline)
            )

        chain = []
        for entity_value, data in entity_map.items():
            indices = sorted(data["indices"])
            chain.append({
                "entity": entity_value,
                "indices": indices,
                "event_count": data["event_count"],
                "correlation": self._generate_correlation_text(
                    entity_value, indices, data["entity_type"]
                ),
            })

        # Sort by event_count descending so most active entities appear first
        chain.sort(key=lambda x: x["event_count"], reverse=True)
        return chain

    @staticmethod
    def _looks_like_ip(value: str) -> bool:
        parts = value.split(".")
        return len(parts) == 4 and all(p.isdigit() for p in parts)

    def _extract_high_risk_entities(self, cross_chain: list, top_n: int = 5) -> list:
        eligible = [e for e in cross_chain if len(e.get("indices", [])) >= 1]
        eligible.sort(
            key=lambda e: (
                len(e.get("indices", [])) >= 2,
                self._looks_like_ip(e.get("entity", "")),
                e.get("event_count", 0),
            ),
            reverse=True,
        )
        top = eligible[:top_n]
        return [
            {
                "type": (
                    e["entity_type"]
                    if "entity_type" in e
                    else ("ip" if self._looks_like_ip(e.get("entity", "")) else "unknown")
                ),
                "value": e.get("entity", ""),
                "event_count": e.get("event_count", 0),
                "indices_seen": e.get("indices", []),
            }
            for e in top
        ]

    @staticmethod
    def _generate_correlation_text(
        entity_value: str, indices: list, entity_type: str
    ) -> str:
        """Generate a human-readable correlation description for an entity."""
        if len(indices) >= 2:
            idx_names = " 和 ".join(indices)
            return (
                f"同一{entity_type} {entity_value} 在 {idx_names} "
                f"索引中同时出现，存在跨索引关联"
            )
        elif len(indices) == 1:
            return f"仅在 {indices[0]} 索引中出现"
        return "无关联数据"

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
            cross_index_evidence_chain=report.get("cross_index_evidence_chain", []),
        )

    def to_json(self, report: dict) -> str:
        return json.dumps(report, indent=2, ensure_ascii=False)
