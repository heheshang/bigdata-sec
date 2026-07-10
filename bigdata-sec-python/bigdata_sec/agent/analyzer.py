import logging
import re

logger = logging.getLogger(__name__)


class AnalysisResultChecker:
    def requires_review(self, analysis_result: dict) -> bool:
        if analysis_result.get("fallback"):
            return True
        risk = analysis_result.get("RISK_ASSESSMENT", "")
        if re.search(r'\bCRITICAL\b', risk, re.IGNORECASE):
            return True
        return False


