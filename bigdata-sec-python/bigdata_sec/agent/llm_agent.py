import logging
import time
import re
from typing import Optional
from bigdata_sec.agent.models import StructuredInput

logger = logging.getLogger(__name__)


class LLMAgent:
    RETRY_MAX = 3
    RETRY_BACKOFF = [1, 4, 15]

    def __init__(self, api_key: str, model: str = "claude-sonnet-4-20250514"):
        self.api_key = api_key
        self.model = model
        self._client = None

    @property
    def client(self):
        if self._client is None:
            import anthropic
            self._client = anthropic.Anthropic(api_key=self.api_key)
        return self._client

    def analyze_threats(self, structured_input: StructuredInput) -> dict:
        prompt = self._build_prompt(structured_input)

        last_error = None
        for attempt in range(self.RETRY_MAX):
            try:
                response = self.client.messages.create(
                    model=self.model,
                    max_tokens=4096,
                    messages=[{"role": "user", "content": prompt}]
                )
                return self._parse_response(response.content[0].text)
            except Exception as e:
                last_error = e
                if attempt < self.RETRY_MAX - 1:
                    wait = self.RETRY_BACKOFF[attempt]
                    logger.warning(
                        f"LLM API attempt {attempt + 1}/{self.RETRY_MAX} failed, "
                        f"retrying in {wait}s: {e}"
                    )
                    time.sleep(wait)

        logger.error(
            f"[D12] LLM API failed after {self.RETRY_MAX} attempts: {last_error}"
        )
        return {
            "error": f"LLM unavailable: {last_error}",
            "fallback": True,
            "requires_manual_review": True,
        }

    def _build_prompt(self, input_data: StructuredInput) -> str:
        events_str = "\n".join(
            f"- [{e.timestamp}] {e.device_id} | {e.event_type} | "
            f"risk={e.risk_level} | src={e.src_ip} dst={e.dst_ip} user={e.user_name}"
            for e in input_data.events[:50]
        )
        return f"""You are a SOC security analyst. Analyze the following security events.

Task ID: {input_data.task_id}
Index Type: {input_data.index_type}
Time Range: {input_data.time_range[0]} to {input_data.time_range[1]}
Total Events: {input_data.total_events}

Events:
{events_str}

Provide:
1. THREAT_SUMMARY: Brief overview of detected threats
2. ATTACK_CHAIN: Reconstructed attack path across events
3. RISK_ASSESSMENT: Risk level per threat (CRITICAL/HIGH/MEDIUM/LOW)
4. AFFECTED_ASSETS: List of affected devices/users
5. RECOMMENDATIONS: Actionable remediation steps"""

    def _parse_response(self, text: str) -> dict:
        result = {}
        sections = re.split(r'\n\d\.\s+', text)
        labels = ["THREAT_SUMMARY", "ATTACK_CHAIN", "RISK_ASSESSMENT",
                   "AFFECTED_ASSETS", "RECOMMENDATIONS"]
        for i, label in enumerate(labels):
            if i + 1 < len(sections):
                result[label] = sections[i + 1].strip()
        return result
