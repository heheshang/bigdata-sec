MARKDOWN_TEMPLATE = """# {title}

**Generated:** {generated_at}
**Task ID:** {task_id}

---

## Summary

{summary}

---

## Attack Chain

{attack_chain}

---

## Risk Assessment

{risk_assessment}

---

## Affected Assets

{affected_assets}

---

## Evidence

- **Total events analyzed:** {evidence_count}

---

## Recommendations

{recommendations}
"""


def render(title: str, generated_at: str, task_id: int, summary: str,
           attack_chain: str, risk_assessment: str, affected_assets: str,
           evidence_count: int, recommendations: str) -> str:
    return MARKDOWN_TEMPLATE.format(
        title=title,
        generated_at=generated_at,
        task_id=task_id,
        summary=summary or "No threats detected.",
        attack_chain=attack_chain or "No attack chain reconstructed.",
        risk_assessment=risk_assessment or "No risks identified.",
        affected_assets=affected_assets or "None.",
        evidence_count=evidence_count,
        recommendations=recommendations or "No recommendations.",
    )
