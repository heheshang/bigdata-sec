# Research: Documented Planned Index Types

- **Query**: Search for any documentation referencing "15-20 indices" or planned index types
- **Scope**: Internal (docs/, .trellis/, plans/)
- **Date**: 2026-07-10

## Findings

### 1. PRD Reference

The only source of "15-20 indices" is the PRD at `.trellis/tasks/07-10-incr2-index-expansion/prd.md`:

```markdown
# Incr2 — 15–20 索引扩展 + BF 优化

## Goal
从 5 核心索引扩展至 15–20 个 ES 安全索引，新增索引模板+样本数据

## Requirements
- TBD

## Acceptance Criteria
- [ ] TBD
```

The PRD is a skeleton — it defines the goal but has **no requirements, no acceptance criteria, and no list of planned index types**.

### 2. Implementation Plan Reference

`docs/plans/2026-07-09-soc-platform-implementation.md` (1807 lines) only covers the 5 core indices:
- `sec-host-*`
- `sec-network-*`
- `sec-app-*`
- `sec-audit-*`
- `sec-auth-*` (visible in mappings but not listed in the plan's ES index table)

No expansion to 15-20 indices is mentioned.

### 3. Architecture Doc Reference

`docs/ARCHITECTURE.md` (currently 1100+ lines) shows the 5 core indices. No section for future/planned indices.

### 4. Data Flow Doc Reference

`docs/DATA_FLOW.md` references only the 4 original indices (missing auth_log). No planned expansion mentioned.

### 5. Other References

| Source | Content | Relevance |
|---|---|---|
| `.trellis/spec/` | Empty directory tree (backend/, guides/) — no spec files written yet | No planned index docs |
| `.trellis/tasks/` | Only one active task (07-10-incr2-index-expansion) | PRD skeleton only |
| Search for "15" in all docs | Only line 1772: "~22 tasks, ~110 steps, ~15-18 dev days" | Not about indices |

### Conclusion

**No documentation lists the specific 10-15 additional index types.** The index type selection is a greenfield decision for the Incr2 task. The recommended 13 index types from the ES Mappings Analysis report (`research/es-index-mappings-analysis.md`) provide a starting point.

## Caveats / Not Found

- The `.trellis/spec/` directory exists but has zero `.md` files — no coding guidelines or index specifications
- The PRD is marked `status: planning` and `Requirements: TBD`, meaning decisions are pending
- The original plan (`2026-07-09-soc-platform-implementation.md`) was written when auth_log was not part of the original 4 — it was added in the actual implementation (5th index). This confirms the index set has been evolving organically
