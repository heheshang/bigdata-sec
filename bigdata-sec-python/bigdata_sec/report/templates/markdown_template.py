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
{cross_chain_section}"""


def render(title: str, generated_at: str, task_id: int, summary: str,
           attack_chain: str, risk_assessment: str, affected_assets: str,
           evidence_count: int, recommendations: str,
           cross_index_evidence_chain: list = None) -> str:
    cross_chain_section = _render_cross_index_chain(cross_index_evidence_chain)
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
        cross_chain_section=cross_chain_section,
    )


def _render_cross_index_chain(chain: list) -> str:
    """Render the cross-index evidence chain section.

    Returns an empty string if the chain is empty or None so the section
    is gracefully omitted from the output.
    """
    if not chain:
        return ""

    rows = []
    for item in chain:
        indices_display = ", ".join(item["indices"])
        rows.append(
            f"| {item['entity']} | {indices_display} "
            f"| {item['event_count']} | {item['correlation']} |"
        )
    table = "\n".join(rows)

    return f"""

---

## 跨索引证据链

| 实体 | 涉及索引 | 事件数 | 关联分析 |
|------|----------|--------|----------|
{table}
"""
