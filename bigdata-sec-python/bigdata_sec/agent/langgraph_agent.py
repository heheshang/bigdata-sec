import json
import logging
import os
import re
from typing import Optional, TypedDict

from langchain_openai import ChatOpenAI
from langgraph.graph import StateGraph, START, END

logger = logging.getLogger(__name__)

ANALYSIS_SECTIONS = [
    "THREAT_SUMMARY",
    "ATTACK_CHAIN",
    "RISK_ASSESSMENT",
    "AFFECTED_ASSETS",
    "RECOMMENDATIONS",
]

MAX_EVENTS_SHOWN = 50


def _format_events(events: list, total: int) -> str:
    shown = events[:MAX_EVENTS_SHOWN]
    lines = []
    for e in shown:
        if isinstance(e, dict):
            lines.append(
                f"- [{e.get('timestamp','')}] {e.get('device_id','')} | "
                f"{e.get('event_type','')} | risk={e.get('risk_level','LOW')} | "
                f"src={e.get('src_ip','-')} dst={e.get('dst_ip','-')} user={e.get('user_name','-')}"
            )
        else:
            lines.append(f"- [{getattr(e,'timestamp','')}] {getattr(e,'device_id','')}")
    text = "\n".join(lines)
    if total > len(shown):
        text += f"\n\nNOTE: Only {len(shown)} of {total} total events are shown."
    return text


def _format_task_info(si: dict) -> str:
    tr = si.get("time_range", ("", ""))
    return (
        f"Task ID: {si.get('task_id', '?')}\n"
        f"Index Type: {si.get('index_type', '?')}\n"
        f"Time Range: {tr[0] if isinstance(tr, (list, tuple)) else ''} to "
        f"{tr[1] if isinstance(tr, (list, tuple)) else ''}\n"
        f"Total Events: {si.get('total_events', 0)}"
    )


def _parse_sections(text: str) -> dict:
    result = {}
    for label in ANALYSIS_SECTIONS:
        pattern = re.compile(
            rf"(?:^|\n)\s*{re.escape(label)}\s*:?\s*(.*?)(?=\n\s*(?:{'|'.join(re.escape(s) for s in ANALYSIS_SECTIONS)})\s*:|\Z)",
            re.DOTALL | re.IGNORECASE,
        )
        match = pattern.search(text)
        if match:
            result[label] = match.group(1).strip()
    return result


def _parse_json(text: str) -> Optional[dict]:
    text = text.strip()
    if text.startswith("```"):
        text = text.strip("`").strip()
        if text.startswith("json"):
            text = text[4:].strip()
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        pass

    match = re.search(r"\{[^{}]*\"THREAT_SUMMARY\"[^{}]*\}", text, re.DOTALL)
    if match:
        try:
            return json.loads(match.group(0))
        except json.JSONDecodeError:
            pass

    match = re.search(r"(\{.*\})", text, re.DOTALL)
    if match:
        try:
            return json.loads(match.group(1))
        except json.JSONDecodeError:
            pass

    return None


class AgentState(TypedDict):
    events_str: str
    task_info: str
    total_events: int
    threat_analysis: str
    risk_assessment_output: str
    final_report: dict
    error: str


def _build_llm() -> Optional[ChatOpenAI]:
    api_key = (
        os.environ.get("LLM_API_KEY")
        or os.environ.get("DEEPSEEK_API_KEY")
        or os.environ.get("ANTHROPIC_API_KEY")
    )
    if not api_key:
        return None

    return ChatOpenAI(
        model=os.environ.get("LLM_MODEL", "deepseek-v4-flash"),
        api_key=api_key,
        base_url=os.environ.get("LLM_BASE_URL", "https://api.deepseek.com"),
        max_tokens=4096,
        temperature=0.3,
    )


def threat_analyst(state: AgentState) -> dict:
    llm = _build_llm()
    if not llm:
        return {"error": "No LLM API key configured"}

    try:
        response = llm.invoke([
            {
                "role": "system",
                "content": (
                    "You are a Senior SOC Security Analyst with 15 years of experience "
                    "in intrusion detection and threat analysis. Analyze the security events "
                    "and identify threats and attack patterns."
                ),
            },
            {
                "role": "user",
                "content": (
                    f"{state['task_info']}\n\n"
                    f"Events:\n{state['events_str']}\n\n"
                    "Provide your analysis as:\n"
                    "THREAT_SUMMARY: Brief overview of detected threats and patterns\n"
                    "ATTACK_CHAIN: Reconstructed attack path or kill chain across events\n\n"
                    "Be specific about IPs, devices, and event types involved."
                ),
            },
        ])
        return {"threat_analysis": response.content}
    except Exception as e:
        logger.warning("Threat analyst node failed: %s", e)
        return {"error": f"Threat analyst failed: {e}"}


def risk_assessor(state: AgentState) -> dict:
    if state.get("error"):
        return {"error": state["error"]}

    llm = _build_llm()
    if not llm:
        return {"error": "No LLM API key configured"}

    try:
        response = llm.invoke([
            {
                "role": "system",
                "content": (
                    "You are a Security Risk Architect specializing in risk scoring, "
                    "blast radius analysis, and asset criticality assessment."
                ),
            },
            {
                "role": "user",
                "content": (
                    f"{state['task_info']}\n\n"
                    f"Events:\n{state['events_str']}\n\n"
                    f"Threat Analysis so far:\n{state.get('threat_analysis', '')}\n\n"
                    "Based on the events and threat analysis above, provide:\n"
                    "RISK_ASSESSMENT: Risk level per threat (CRITICAL/HIGH/MEDIUM/LOW) "
                    "with justification\n"
                    "AFFECTED_ASSETS: List of affected devices, users, and estimated blast radius"
                ),
            },
        ])
        return {"risk_assessment_output": response.content}
    except Exception as e:
        logger.warning("Risk assessor node failed: %s", e)
        return {"error": f"Risk assessor failed: {e}"}


def report_writer(state: AgentState) -> dict:
    if state.get("error"):
        return {"error": state["error"]}

    llm = _build_llm()
    if not llm:
        return {"error": "No LLM API key configured"}

    try:
        response = llm.invoke([
            {
                "role": "system",
                "content": (
                    "You are a Security Report Editor. Your only job is to synthesize "
                    "the provided analysis into a structured JSON. Output ONLY valid JSON "
                    "with no additional text, markdown, or explanation."
                ),
            },
            {
                "role": "user",
                "content": (
                    f"Task Information:\n{state['task_info']}\n\n"
                    f"Threat Analysis:\n{state.get('threat_analysis', '')}\n\n"
                    f"Risk Assessment:\n{state.get('risk_assessment_output', '')}\n\n"
                    "Combine the above analysis into this exact JSON structure:\n"
                    "{\n"
                    '  "THREAT_SUMMARY": "...",\n'
                    '  "ATTACK_CHAIN": "...",\n'
                    '  "RISK_ASSESSMENT": "...",\n'
                    '  "AFFECTED_ASSETS": "...",\n'
                    '  "RECOMMENDATIONS": "..."\n'
                    "}\n\n"
                    "RECOMMENDATIONS must contain actionable remediation steps. "
                    "Output ONLY the JSON, no other text."
                ),
            },
        ])

        parsed = _parse_json(response.content)
        if parsed:
            return {"final_report": parsed}
        sections = _parse_sections(response.content)
        if sections and len(sections) >= 3:
            logger.info("Used section parser as JSON fallback in report writer")
            return {"final_report": sections}
        logger.warning("Could not parse report writer output")
        return {"error": "Report writer output parsing failed", "final_report": {"error": "Output parsing failed", "fallback": True}}
    except Exception as e:
        logger.warning("Report writer node failed: %s", e)
        return {"error": f"Report writer failed: {e}", "final_report": {"error": f"Report writer failed: {e}", "fallback": True}}


def should_continue(state: AgentState) -> str:
    if state.get("error"):
        return "end"
    return "continue"


class LangGraphAgent:
    def __init__(self):
        self.graph = self._build_graph()

    def _build_graph(self):
        builder = StateGraph(AgentState)

        builder.add_node("threat_analyst", threat_analyst)
        builder.add_node("risk_assessor", risk_assessor)
        builder.add_node("report_writer", report_writer)

        builder.add_edge(START, "threat_analyst")
        builder.add_edge("threat_analyst", "risk_assessor")
        builder.add_edge("risk_assessor", "report_writer")
        builder.add_conditional_edges(
            "report_writer",
            should_continue,
            {"continue": END, "end": END},
        )

        return builder.compile()

    def analyze(self, structured_input: dict) -> Optional[dict]:
        events = structured_input.get("events", [])
        total = structured_input.get("total_events", len(events))
        events_str = _format_events(
            [e if isinstance(e, dict) else e.__dict__ for e in events],
            total,
        )
        task_info = _format_task_info(structured_input)

        initial_state: AgentState = {
            "events_str": events_str,
            "task_info": task_info,
            "total_events": total,
            "threat_analysis": "",
            "risk_assessment_output": "",
            "final_report": {},
            "error": "",
        }

        try:
            result = self.graph.invoke(initial_state)
            final_report = result.get("final_report", {})
            if final_report and not final_report.get("fallback"):
                return final_report
            sections = _parse_sections(result.get("threat_analysis", ""))
            if sections:
                logger.info("Fell back to threat_analysis section parse")
            error_msg = result.get("error", "")
            if error_msg:
                logger.warning("LangGraph analysis had errors: %s", error_msg)
            return None
        except Exception as e:
            logger.warning("LangGraph invoke failed: %s", e)
            return None
