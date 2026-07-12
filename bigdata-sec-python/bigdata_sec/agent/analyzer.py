import logging
import re

logger = logging.getLogger(__name__)


class AnalysisResultChecker:
    def requires_review(self, analysis_result: dict) -> bool:
        if analysis_result.get("fallback"):
            logger.info("Analysis requires review: LLM fallback mode")
            return True
        risk = analysis_result.get("RISK_ASSESSMENT", "")
        if re.search(r'\bCRITICAL\b', risk, re.IGNORECASE):
            logger.info("Analysis requires review: CRITICAL risk assessment")
            return True
        logger.info("Analysis auto-approved: no CRITICAL risk, LLM available")
        return False


