import argparse
import json
import logging
import os
import sys
from typing import Optional

from bigdata_sec.agent.analyzer import AnalysisResultChecker
from bigdata_sec.agent.llm_agent import LLMAgent
from bigdata_sec.agent.structurizer import Structurizer

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] [%(task_id)s] %(name)s: %(message)s",
)
logger = logging.getLogger("run_agent")


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Run SOC security analysis")
    parser.add_argument("--input", required=True, help="JSON input string")
    return parser.parse_args()


def build_structured_input(raw: dict) -> dict:
    events = raw.get("events", [])
    total = raw.get("total_events", len(events))
    time_range = (
        min((e.get("timestamp", "") or e.get("@timestamp", "")) for e in events)
        if events else ("", "")
    )
    structurizer = Structurizer()
    structured = structurizer.structurize(
        task_id=raw["task_id"],
        index_type=raw["index_type"],
        time_range=(time_range, time_range),
        raw_events=events,
        max_events=500,
    )
    return {
        "task_id": raw["task_id"],
        "index_type": raw["index_type"],
        "time_range": (time_range, time_range),
        "total_events": total,
        "events": [e for e in structured.events],
        "truncation_stats": structured.truncation_stats,
    }


def run_llm_analysis(structured_input: dict) -> Optional[dict]:
    api_key = os.environ.get("ANTHROPIC_API_KEY") or os.environ.get("LLM_API_KEY")
    if not api_key:
        logger.warning("No API key found, skipping LLM analysis")
        return None

    from bigdata_sec.agent.models import StructuredInput as SI
    llm_input = SI(
        task_id=structured_input["task_id"],
        index_type=structured_input["index_type"],
        time_range=structured_input["time_range"],
        total_events=structured_input["total_events"],
        events=structured_input["events"],
        truncation_stats=structured_input.get("truncation_stats"),
    )

    llm_agent = LLMAgent(api_key=api_key)
    return llm_agent.analyze_threats(llm_input)


def run_rule_analysis(structured_input: dict) -> dict:
    events = structured_input["events"]
    risk_counts = {"CRITICAL": 0, "HIGH": 0, "MEDIUM": 0, "LOW": 0}
    for e in events:
        rl = (e.risk_level or "LOW").upper()
        if rl in risk_counts:
            risk_counts[rl] += 1

    threat_summary_parts = []
    if risk_counts["CRITICAL"] > 0:
        threat_summary_parts.append(f"{risk_counts['CRITICAL']} CRITICAL")
    if risk_counts["HIGH"] > 0:
        threat_summary_parts.append(f"{risk_counts['HIGH']} HIGH")
    total_flagged = risk_counts["CRITICAL"] + risk_counts["HIGH"]
    total_flagged += risk_counts["MEDIUM"]

    device_ids = sorted(set(e.device_id for e in events if e.device_id))

    return {
        "THREAT_SUMMARY": (
            f"Rule-based analysis: {', '.join(threat_summary_parts) if threat_summary_parts else 'No threats detected'}. "
            f"Total events: {len(events)}."
        ),
        "ATTACK_CHAIN": (
            "Attack chain reconstruction not available without LLM."
        ),
        "RISK_ASSESSMENT": (
            "CRITICAL" if risk_counts["CRITICAL"] > 0 else
            "HIGH" if risk_counts["HIGH"] > 0 else
            "MEDIUM" if risk_counts["MEDIUM"] > 0 else "LOW"
        ),
        "AFFECTED_ASSETS": ", ".join(device_ids[:20]) if device_ids else "None",
        "RECOMMENDATIONS": (
            "Review CRITICAL and HIGH severity events manually. "
            "Configure LLM API key for AI-powered analysis."
        ),
        "fallback": True,
    }


def main():
    import time as time_module
    start_ts = time_module.time()
    args = parse_args()

    try:
        raw = json.loads(args.input)
    except json.JSONDecodeError as e:
        logger.error("Invalid JSON input: %s", e)
        sys.exit(1)

    task_id = raw.get("task_id", "?")
    index_type = raw.get("index_type", "?")
    total_events = raw.get("total_events", 0)
    logger.info("Agent start: task_id=%s index=%s total_events=%s",
                task_id, index_type, total_events,
                extra={"task_id": task_id})

    structured_input = build_structured_input(raw)

    analysis = run_llm_analysis(structured_input)
    if analysis is None:
        logger.info("LLM unavailable, using rule-based fallback", extra={"task_id": task_id})
        analysis = run_rule_analysis(structured_input)

    checker = AnalysisResultChecker()
    analysis["requires_manual_review"] = checker.requires_review(analysis)

    elapsed = time_module.time() - start_ts
    logger.info("Agent done: task_id=%s elapsed=%.2fs requires_review=%s",
                task_id, elapsed, analysis.get("requires_manual_review"),
                extra={"task_id": task_id})

    print(json.dumps(analysis, default=str))


if __name__ == "__main__":
    main()
