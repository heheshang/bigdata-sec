import logging
import time
import re
from bigdata_sec.agent.models import StructuredInput

logger = logging.getLogger(__name__)

ANALYSIS_SECTIONS = [
    "THREAT_SUMMARY",
    "ATTACK_CHAIN",
    "RISK_ASSESSMENT",
    "AFFECTED_ASSETS",
    "RECOMMENDATIONS",
]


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
        logger.info("LLM analyze start: task_id=%s events=%s total=%s",
                    structured_input.task_id,
                    len(structured_input.events),
                    structured_input.total_events)

        last_error = None
        for attempt in range(self.RETRY_MAX):
            try:
                attempt_start = time.time()
                response = self.client.messages.create(
                    model=self.model,
                    max_tokens=4096,
                    timeout=120,
                    messages=[{"role": "user", "content": prompt}]
                )
                llm_elapsed = time.time() - attempt_start
                result = self._parse_response(response.content[0].text)
                logger.info("LLM success: attempt=%d/%d elapsed=%.2fs sections=%d",
                            attempt + 1, self.RETRY_MAX, llm_elapsed, len(result))
                return result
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
        shown = input_data.events[:50]
        events_str = "\n".join(
            f"- [{e.timestamp}] {e.device_id} | {e.event_type} | "
            f"risk={e.risk_level} | src={e.src_ip} dst={e.dst_ip} user={e.user_name}"
            for e in shown
        )

        trunc_warning = ""
        if input_data.total_events > len(shown):
            trunc_warning = (
                f"\n\nNOTE: Only {len(shown)} of {input_data.total_events} total events "
                f"are shown above due to length constraints. The analysis should be "
                f"based on this representative sample."
            )

        return f"""You are a SOC security analyst. Analyze the following security events.

Task ID: {input_data.task_id}
Index Type: {input_data.index_type}
Time Range: {input_data.time_range[0]} to {input_data.time_range[1]}
Total Events: {input_data.total_events}

Events:
{events_str}{trunc_warning}

Provide:
1. THREAT_SUMMARY: Brief overview of detected threats
2. ATTACK_CHAIN: Reconstructed attack path across events
3. RISK_ASSESSMENT: Risk level per threat (CRITICAL/HIGH/MEDIUM/LOW)
4. AFFECTED_ASSETS: List of affected devices/users
5. RECOMMENDATIONS: Actionable remediation steps"""

    def _parse_response(self, text: str) -> dict:
        result = {}
        for label in ANALYSIS_SECTIONS:
            pattern = re.compile(
                rf"(?:^|\n)\s*{re.escape(label)}\s*:?\s*(.*?)(?=\n\s*(?:{'|'.join(re.escape(s) for s in ANALYSIS_SECTIONS)})\s*:|\Z)",
                re.DOTALL | re.IGNORECASE
            )
            match = pattern.search(text)
            if match:
                result[label] = match.group(1).strip()

        missing = [s for s in ANALYSIS_SECTIONS if s not in result]
        if missing:
            logger.warning(f"LLM response missing sections: {missing}")

        return result
