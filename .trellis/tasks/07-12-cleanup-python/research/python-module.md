# Research: bigdata-sec-python Module

- **Query**: Explore the entire bigdata-sec-python module — structure, classes, CLI flow, data models, tests, and auxiliary files
- **Scope**: Internal (all source files, tests, config, scripts, benchmark, Airflow DAG)
- **Date**: 2026-07-12

## Directory Structure (After Cleanup)

```
bigdata-sec-python/
├── .env                          # LLM_API_KEY, LLM_MODEL, LLM_BASE_URL
├── .env.example                  # Template with sk-915acdc627564fa69a409ada729e9ab
├── .idea/                        # PyCharm/IntelliJ project config
│   └── ...
├── .venv/                        # Python venv (CPython 3.11, 3.12 pyc files coexist)
├── airflow/
│   ├── requirements.txt          # apache-airflow==2.8.0, apache-airflow-providers-http>=4.5.0
│   └── dags/
│       ├── .gitkeep
│       └── threat_hunt_pipeline.py
├── benchmark/
│   └── benchmark_bloom_filter.py
├── bigdata_sec/                  # Main package
│   ├── __init__.py               # Empty
│   ├── agent/                    # CLI + analysis logic
│   │   ├── __init__.py           # Empty
│   │   ├── models.py             # Data models
│   │   ├── structurizer.py       # Event parsing + dedup + truncation
│   │   ├── analyzer.py           # AnalysisResultChecker
│   │   ├── langgraph_agent.py    # LangGraph StateGraph, nodes, LLM
│   │   └── run_agent.py          # CLI entry point
│   └── report/                   # Report generation
│       ├── __init__.py           # Empty
│       ├── report_generator.py   # ReportGenerator class
│       └── templates/
│           ├── __init__.py       # Empty
│           └── markdown_template.py  # MarkdownTemplate renderer
├── bigdata_sec_python.egg-info/  # Editable install metadata
├── scripts/
│   └── generate_sample_data.py   # Sample event generator (14 new index types)
├── tests/
│   ├── __init__.py               # Empty
│   ├── test_structurizer.py      # 6 tests for Structurizer
│   ├── test_langgraph_agent.py   # 5 test classes for LangGraphAgent
│   ├── test_report_generator.py  # 12 tests for ReportGenerator
│   └── test_index_templates.py   # 16 tests for ES index templates (cross-project)
├── Dockerfile                    # python:3.11-slim based, runs pytest
├── pyproject.toml                # pytest config only: testpaths=["tests"], pythonpath=["."]
├── requirements.txt              # pytest>=7.4.0, python-dotenv
├── setup.py                      # setuptools with extras_require["langgraph"]
└── uv.lock                       # Locked by uv
```

---

## 1. Data Models (`bigdata_sec/agent/models.py`)

### SecurityEvent (line 5-14)
```python
@dataclass
class SecurityEvent:
    timestamp: str
    device_id: str
    event_type: str
    risk_level: Optional[str]
    src_ip: Optional[str]
    dst_ip: Optional[str]
    user_name: Optional[str]
    raw_fields: dict = field(default_factory=dict)
```
- All fields are `str` except `raw_fields` (dict)
- `timestamp`, `device_id`, `event_type` are required; the rest are Optional

### TruncationStats (line 17-23)
```python
@dataclass
class TruncationStats:
    total_received: int      # raw event count before dedup
    after_dedup: int         # count after dedup
    by_risk: dict            # {"CRITICAL": N, "HIGH": N, "MEDIUM": N, "LOW": N}
    after_truncation: int    # count after max_events limit
    high_risk_lost: int      # CRITICAL+HIGH events lost to truncation
```

### StructuredInput (line 26-33)
```python
@dataclass
class StructuredInput:
    task_id: int
    index_type: str
    time_range: tuple
    total_events: int
    events: List[SecurityEvent]
    truncation_stats: Optional[TruncationStats] = None
    cross_index_correlation: Optional[dict] = None
```
- `task_id` is `int` in the dataclass but passed as string from JSON
- `cross_index_correlation` field exists but is never populated

---

## 2. CLI Flow (`bigdata_sec/agent/run_agent.py`)

### Entry Point — `main()` (line 95-133)
```
main():
  1. load_dotenv()                        ← loads .env from project root
  2. parse_args()                         ← argparse: --input (JSON string)
  3. json.loads(args.input)               ← required arg
  4. build_structured_input(raw)          ← parses + dedups + truncates
  5. run_langgraph_analysis(structured)   ← tries LangGraph LLM analysis
  6. if None or fallback: run_rule_analysis() ← rule-based fallback
  7. AnalysisResultChecker.requires_review(analysis)
  8. print(json.dumps(analysis, default=str))
```

### CLI Arguments (line 21-24)
- `--input` (required): JSON string containing `task_id`, `index_type`, `events` array, optional `total_events`

### `build_structured_input()` (line 27-49)
- Extracts `events` from raw JSON
- Computes `time_range` from min/max timestamps (handles `timestamp` or `@timestamp`)
- Instantiates `Structurizer` and calls `structurize(task_id, index_type, time_range, raw_events, max_events=500)`
- Returns a plain dict (not StructuredInput dataclass) with:
  - `task_id`, `index_type`, `time_range`, `total_events`
  - `events`: list of SecurityEvent objects
  - `truncation_stats`: TruncationStats object

### `run_langgraph_analysis()` (line 52-54)
- Instantiates `LangGraphAgent()` and calls `.analyze(structured_input)`
- Returns `dict` or `None`

### `run_rule_analysis()` (line 57-92)
- Counts events by risk level (CRITICAL/HIGH/MEDIUM/LOW)
- Builds `THREAT_SUMMARY` string
- Sets `ATTACK_CHAIN` to "not available without LLM"
- Sets `RISK_ASSESSMENT` to highest risk level found
- Lists up to 20 unique `device_id`s in `AFFECTED_ASSETS`
- Static `RECOMMENDATIONS`
- Sets `"fallback": True`

### Output
- JSON with keys: `THREAT_SUMMARY`, `ATTACK_CHAIN`, `RISK_ASSESSMENT`, `AFFECTED_ASSETS`, `RECOMMENDATIONS`, `requires_manual_review`, optionally `fallback`

---

## 3. Structurizer (`bigdata_sec/agent/structurizer.py`)

### Class: `Structurizer`
- **Constant**: `MAX_EVENTS_PER_BATCH = 500` (line 9)
- Single method class (one public method)

### `structurize()` (line 11-65)
**Signature:**
```python
def structurize(
    self,
    task_id: int,
    index_type: str,
    time_range: tuple,
    raw_events: List[Dict],
    max_events: int = MAX_EVENTS_PER_BATCH,
) -> StructuredInput:
```

**Pipeline:**
1. **Parse** — Map each raw dict through `_parse()` → `SecurityEvent`
2. **Dedup** — Use `(timestamp, device_id, event_type)` tuple as dedup key via `set()` (line 21-27). First occurrence wins.
3. **Count by risk** — Tabulate into `by_risk` dict (CRITICAL/HIGH/MEDIUM/LOW) (line 29-33)
4. **Sort by risk** — Sort ascending: CRITICAL(0) < HIGH(1) < MEDIUM(2) < LOW(3) (line 35-36)
5. **Truncate** — `unique[:max_events]` (line 37). High-risk items sort first so they survive truncation.
6. **Track high-risk loss** — Compare CRITICAL+HIGH before/after truncation (line 39-41)
7. **Build stats** — `TruncationStats` object (line 43-49)
8. **Warn if high-risk lost** — Log `[D11] Dropped N CRITICAL/HIGH events...` (line 51-56)
9. **Return** — `StructuredInput` (line 58-65)

### `_parse()` (line 67-80)
**Signature:**
```python
def _parse(self, raw: Dict) -> SecurityEvent:
```

**Field mapping:**
| SecurityEvent field | Primary key | Fallback key |
|---|---|---|
| `timestamp` | `timestamp` | `@timestamp` |
| `device_id` | `device_id` | `host` |
| `event_type` | `event_type` | `action` |
| `risk_level` | `risk_level` | `severity` |
| `src_ip` | `src_ip` | — |
| `dst_ip` | `dst_ip` | — |
| `user_name` | `user_name` | — |
| `raw_fields` | All remaining keys (excludes above 10 field names) | — |

---

## 4. LangGraphAgent (`bigdata_sec/agent/langgraph_agent.py`)

### Constants
- `ANALYSIS_SECTIONS` (line 12-18): `["THREAT_SUMMARY", "ATTACK_CHAIN", "RISK_ASSESSMENT", "AFFECTED_ASSETS", "RECOMMENDATIONS"]`
- `MAX_EVENTS_SHOWN` (line 20): `50`

### AgentState TypedDict (line 93-100)
```python
class AgentState(TypedDict):
    events_str: str                    # Formatted event text
    task_info: str                     # Task metadata text
    total_events: int
    threat_analysis: str               # Output from threat_analyst node
    risk_assessment_output: str        # Output from risk_assessor node
    final_report: dict                 # Output from report_writer node
    error: str                         # Error message if any node fails
```

### StateGraph Structure (`_build_graph()`, line 252-268)

```
START → threat_analyst → risk_assessor → report_writer → END
                                            │
                                    conditional edge:
                                    "continue" → END
                                    "end" → END
```

**Three nodes:**
1. **`threat_analyst`** (line 121-151): System prompt = Senior SOC Security Analyst. Analyzes events, produces THREAT_SUMMARY and ATTACK_CHAIN.
2. **`risk_assessor`** (line 154-187): System prompt = Security Risk Architect. Produces RISK_ASSESSMENT and AFFECTED_ASSETS. Depends on `threat_analyst` output.
3. **`report_writer`** (line 190-239): System prompt = Security Report Editor. Synthesizes all prior analysis into a structured JSON. Attempts JSON parse first, falls back to section parser.

**Conditional edge:** `should_continue()` (line 242-245) — if `error` is set, goes to `"end"`, else `"continue"`. Both routes go to END.

### LLM Configuration (`_build_llm()`, line 103-118)
- **API key priority**: `LLM_API_KEY` > `DEEPSEEK_API_KEY` > `ANTHROPIC_API_KEY`
- **Model**: `LLM_MODEL` env var (default: `"deepseek-v4-flash"`)
- **Base URL**: `LLM_BASE_URL` env var (default: `"https://api.deepseek.com"`)
- **Temperature**: `0.3`
- **Max tokens**: `4096`
- Returns `None` if no API key found

### Output Parsing

**`_parse_json()`** (line 65-90):
1. Strip markdown code fences (```json ... ```)
2. `json.loads()` directly
3. Regex search for JSON object containing `"THREAT_SUMMARY"`
4. Regex search for any `{...}` block

**`_parse_sections()`** (line 52-62):
- Regex: `(LABEL): (content)` for each of the 5 ANALYSIS_SECTIONS
- Multiline content captured until next section label

### `analyze()` method (line 270-303)
1. Formats events using `_format_events()` — limits to `MAX_EVENTS_SHOWN` (50), appends truncation note if more
2. Formats task info using `_format_task_info()`
3. Creates `initial_state`
4. Calls `self.graph.invoke(initial_state)`
5. If `final_report` exists and not fallback → return it
6. Otherwise fallback: try `_parse_sections(threat_analysis)` → return None
7. On exception → return None

### `_format_events()` (line 23-38)
- Takes `events` list and `total` count
- Shows up to 50 events
- Format: `- [timestamp] device_id | event_type | risk=level | src=ip dst=ip user=user`
- Appends `NOTE: Only N of M total events are shown.` if truncated

### `_format_task_info()` (line 41-49)
- Format: multi-line string with Task ID, Index Type, Time Range, Total Events
- Handles missing keys with `'?'` defaults

---

## 5. AnalysisResultChecker (`bigdata_sec/agent/analyzer.py`)

### Class: `AnalysisResultChecker` (line 7-17)

```python
class AnalysisResultChecker:
    def requires_review(self, analysis_result: dict) -> bool:
```

**Logic:**
1. Returns `True` if `"fallback"` key is truthy → "LLM fallback mode"
2. Returns `True` if `"RISK_ASSESSMENT"` value matches regex `\bCRITICAL\b` (case-insensitive)
3. Otherwise returns `False` → "auto-approved"

Used in `run_agent.py` line 122-123 to set `requires_manual_review` on the output.

---

## 6. ReportGenerator (`bigdata_sec/report/report_generator.py`)

### Class: `ReportGenerator` (line 11-188)

### `generate()` (line 12-29)
```python
def generate(self, analysis_result: dict, task_info: dict) -> dict:
```
- Creates a report dict with fixed structure:
  - `title`, `generated_at` (UTC ISO8601), `task_id`
  - `summary`, `attack_chain`, `risk_assessment`, `affected_assets`
  - `evidence_count`, `recommendations`, `report_type`
  - `llm_fallback`, `requires_manual_review`
  - `cross_index_evidence_chain` (starts as empty list)

### `build_report()` (line 31-68)
```python
def build_report(self, bundles: list, task_info: dict, analysis_result: Optional[dict] = None) -> dict:
```
- Orchestrator: calls `generate()`, then builds cross-index evidence chain from `bundles`
- `bundles` schema: list of dicts with `entity` (type, value), `source_index`, `timeline`, `statistics`
- Extracts high-risk entities
- Derives `evidence_count` from bundles if not in task_info
- Returns complete report dict

### `_build_cross_index_chain()` (line 70-126)
- Groups timeline events by entity (value)
- Collects unique source indices per entity
- Sorts by event_count descending
- Returns list of `{entity, indices, event_count, correlation}`

### `_extract_high_risk_entities()` (line 133-156)
- Filters entities seen in ≥1 index
- Sort key: multi-index entities first > looks-like-IP > event_count
- Returns top N (default 5) as `{type, value, event_count, indices_seen}`

### `_generate_correlation_text()` (line 158-171)
- Chinese text: "同一{type} {value} 在 {indices} 索引中同时出现，存在跨索引关联"
- Single index: "仅在 {index} 索引中出现"
- Empty: "无关联数据"

### `to_markdown()` (line 173-185)
```python
def to_markdown(self, report: dict) -> str:
```
- Delegates to `markdown_template.render()` with keyword arguments

### `to_json()` (line 187-188)
```python
def to_json(self, report: dict) -> str:
```
- `json.dumps(report, indent=2, ensure_ascii=False)`

### `_looks_like_ip()` (static, line 128-131)
- Simple heuristic: 4 dot-separated segments that are all digits

---

## 7. MarkdownTemplate (`bigdata_sec/report/templates/markdown_template.py`)

### Template string (line 1-41)
```markdown
# {title}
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
{cross_chain_section}
```

### `render()` (line 44-60)
```python
def render(title, generated_at, task_id, summary, attack_chain,
           risk_assessment, affected_assets, evidence_count,
           recommendations, cross_index_evidence_chain=None) -> str:
```
- All parameters have fallback defaults (`"No threats detected."`, `"No attack chain reconstructed."`, etc.)
- Renders cross-index chain via `_render_cross_index_chain()`

### `_render_cross_index_chain()` (line 63-90)
- If chain is empty/None → returns `""` (section omitted)
- Otherwise renders a Chinese table:
  ```markdown
  ## 跨索引证据链
  | 实体 | 涉及索引 | 事件数 | 关联分析 |
  |------|----------|--------|----------|
  | entity | indices | event_count | correlation |
  ```

---

## 8. Test Files

### `tests/test_structurizer.py` (81 lines, 6 tests)

| Test | What it tests |
|---|---|
| `test_basic_structurize` | Parses 2 raw events, verifies task_id, index_type, total_events |
| `test_dedup` | 2 identical events dedup to 1 |
| `test_truncation_keeps_high_risk` | 601 events with 1 CRITICAL; CRITICAL sorted first in truncated 500 |
| `test_truncation_stats` | 600 identical events → 1 after dedup, high_risk_lost=0 |
| `test_empty_events` | Empty input → 0 events |
| `test_mixed_risk_truncation` | 602 events (CRITICAL+HIGH+600 LOW); CRITICAL and HIGH appear first |

### `tests/test_langgraph_agent.py` (203 lines, 5 test classes, 12 tests)

| Class | Tests | What it tests |
|---|---|---|
| `TestFormatEvents` | 3 | Dict format, truncation note (50 of 60), no truncation for 1 event |
| `TestFormatTaskInfo` | 2 | Basic formatting, defaults for empty input |
| `TestParseSections` | 4 | All 5 sections, partial (1 section), empty, multiline |
| `TestParseJson` | 4 | Valid JSON, code fence ```json, embedded in text, invalid |
| `TestBuildLLM` | 2 | Returns None without API key, returns ChatOpenAI with LLM_API_KEY |
| `TestLangGraphAgent` | 4 | Full graph success, no API key, LLM failure, section fallback |

**Mocking strategy in `TestLangGraphAgent`:**
- Mocks `ChatOpenAI` constructor to return a MagicMock
- MagicMock `.invoke.side_effect` returns 3 consecutive MagicMock(content=...) — one per node
- `test_full_graph_success`: third invoke returns valid JSON → parsed and returned
- `test_graph_section_fallback`: third invoke returns section-formatted text → falls back to section parser

### `tests/test_report_generator.py` (221 lines, 12 tests)

| Test | What it tests |
|---|---|
| `test_generate_basic_report` | Full analysis dict → report with title, summary, task_id, evidence_count |
| `test_generate_fallback_report` | Fallback analysis → llm_fallback=True, requires_manual_review=True |
| `test_generate_empty_analysis` | Empty analysis → empty strings, 0 evidence |
| `test_to_markdown` | Report → markdown string, verifies headings and values |
| `test_to_markdown_with_cross_index_chain` | Cross-index chain → Chinese section rendered |
| `test_to_json` | Report → JSON string |
| `test_build_report_with_bundles` | 3 bundles (2 for same IP) → 2 entities in cross-index chain, sorted by count |
| `test_build_report_no_bundles` | Empty bundles → empty chain, 0 evidence, empty high_risk_entities |
| `test_high_risk_entities_multi_index_first` | 4 entities → multi-index sorted first, IP-type detection |
| `test_high_risk_entities_top_n` | top_n=2 → only 2 returned |
| `test_high_risk_entities_empty` | Empty chain → empty list |
| `test_build_report_includes_high_risk_entities` | Verifies high_risk_entities in build_report output |

### `tests/test_index_templates.py` (296 lines, 16 tests)
**Important:** This test file validates ES index template JSON files from the **sibling directory** `bigdata-sec-es/mappings/` (not from the Python project). It tests:
- Valid JSON parsing
- Top-level structure (`index_patterns`, `template`)
- Template settings (ILM policy, rollover alias, shard count, replicas, refresh interval)
- Mappings (dynamic: strict, common fields, field types, raw_log not indexed)
- `auth_log.json` specific: no ECS dotted fields, has flat underscore fields
- Index pattern format (`sec-{type}-*`)
- Cross-file uniqueness of patterns

---

## 9. Config Files

### `setup.py` (17 lines)
```python
setup(
    name="bigdata-sec-python",
    version="1.0.0.dev0",
    packages=find_packages(),
    install_requires=["python-dotenv>=1.0.0"],
    extras_require={
        "langgraph": ["langgraph>=1.2.0", "langchain-openai>=0.3.0"],
    },
    python_requires=">=3.9",
)
```
- Zero runtime deps in base install (only `python-dotenv`)
- LangGraph support is optional via `pip install bigdata-sec-python[langgraph]`

### `pyproject.toml` (3 lines)
```toml
[tool.pytest.ini_options]
testpaths = ["tests"]
pythonpath = ["."]
```
- Only pytest configuration

### `requirements.txt` (4 lines)
```
# BigDataSec Python dependencies
pytest>=7.4.0
python-dotenv
```
- Development-only: pytest and python-dotenv
- No langgraph/langchain deps listed here

### `Dockerfile` (11 lines)
```dockerfile
FROM python:3.11-slim
WORKDIR /app
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
COPY requirements.txt setup.py pyproject.toml ./
RUN pip install --no-cache-dir -r requirements.txt
COPY bigdata_sec/ bigdata_sec/
RUN pip install --no-cache-dir -e .
USER appuser
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD python -c "import bigdata_sec; print('ok')" || exit 1
CMD ["python", "-m", "pytest", "tests/", "-v"]
```
- Multi-stage-ish pattern (single stage)
- Installs requirements.txt first, then the package in editable mode
- Default CMD runs pytest

### `.env.example` / `.env`
```
LLM_API_KEY=sk-your-key-here
LLM_MODEL=deepseek-v4-flash
LLM_BASE_URL=https://api.deepseek.com
```
- `LLM_API_KEY` is the primary config
- `LLM_MODEL` defaults to `deepseek-v4-flash`
- `LLM_BASE_URL` defaults to `https://api.deepseek.com`

---

## 10. Airflow DAG (`airflow/dags/threat_hunt_pipeline.py`)

### DAG: `threat_hunt_pipeline` (line 44-203)
- Schedule: `None` (triggered via REST API)
- Start date: 2026-07-01
- Tags: `["security", "hunt", "mining"]`

### Flow
```
parse_conf → build_mining_commands → [mine × N indices] → aggregate_check → callback_java_api
```

### Tasks:
1. **`parse_conf`** (TaskFlow, line 60-98): Validates required conf keys (`task_id`, `indices`, `window_start`, `window_end`, `baseline_date`). Merges defaults for ES hosts, script paths, fingerprint fields.
2. **`build_mining_commands`** (TaskFlow, line 100-127): Builds `spark-submit` command strings — one per index. References `mining_historical_diff.py` script.
3. **`mine`** (Mapped BashOperator, line 169-175): Uses `.expand()` for dynamic parallel execution per index.
4. **`aggregate_check`** (TaskFlow, line 129-160): Globs for bundle JSON files per index, pushes results to XCom.
5. **`callback_java_api`** (SimpleHttpOperator, line 179-198): POSTs back to the Java API with `status=mining_done` and index results.

### Default Fingerprint Fields (line 35-41)
```python
DEFAULT_FINGERPRINT_FIELDS = {
    "host": "src_ip,event_type,host.name",
    "network": "src_ip,dst_ip,protocol",
    "app": "src_ip,event_type,app_name",
    "audit": "user_name,event_type,process_name",
    "auth": "source.ip,auth.action,auth.user",
}
```

---

## 11. Benchmark (`benchmark/benchmark_bloom_filter.py`)

- 306 lines, standalone CLI script
- Entry: `python benchmark_bloom_filter.py --sizes 1000,10000 --error-rates 0.01`
- Tests `pybloom-live` BloomFilter for:
  - Build time, memory usage, serialized/broadcast size, throughput, actual FP rate
- Two modes: `direct` (UDF per-row) and `batch` (mapPartitions)
- Reports side-by-side comparison or single-mode results
- Supports CSV output

---

## 12. Scripts (`scripts/generate_sample_data.py`)

- 629 lines, standalone CLI script
- Generates sample security events for 14 new index types (+ 5 original without specific generators)
- Index types with generators: `dns`, `proxy`, `firewall`, `process`, `file`, `registry`, `cloud`, `container`, `kubernetes`, `threat`, `alert`, `vulnerability`, `email`, `dlp`
- Outputs NDJSON to stdout (`--dry-run`) or bulk-indexes to ES
- Each generator function produces a dict with index-specific fields (e.g., `_gen_dns` produces `query`, `query_type`, `response_code`, etc.)

---

## 13. Key Observations & Caveats

### Cross-Dataclass/JSON Type Mismatch
- `StructuredInput.task_id` is `int` in the dataclass, but CLI `build_structured_input()` passes it as whatever type comes from JSON (likely `int` from JSON, but could be str)
- `build_structured_input()` returns a plain `dict`, not `StructuredInput` — the dataclass is only used inside `Structurizer.structurize()`

### Dead / Unused Code
- `StructuredInput.cross_index_correlation` field exists but is never populated anywhere
- `_parse_json()` in `langgraph_agent.py` has three fallback strategies but the section parser is the real fallback
- `test_index_templates.py` tests ES mappings from a sibling project (`bigdata-sec-es/mappings/`) — it's cross-project and may not be relevant to Python module cleanup

### Dependency at Runtime
- `run_agent.py` imports `LangGraphAgent` unconditionally (line 11), but its deps (`langgraph`, `langchain-openai`) are in `extras_require` — will `ImportError` if not installed
- This is handled by the fallback in `main()`: if `run_langgraph_analysis()` returns None, `run_rule_analysis()` is used

### LLM Key Resolution
- `_build_llm()` checks `LLM_API_KEY`, `DEEPSEEK_API_KEY`, `ANTHROPIC_API_KEY` in that order — but `ChatOpenAI` is used regardless, which expects an OpenAI-compatible API key

### Template Formatting Weakness
- `MARKDOWN_TEMPLATE` uses `.format()` which will crash if any field contains curly braces (`{` or `}`) — no escaping mechanism

### Test Coverage Blind Spots
- `AnalysisResultChecker` has no dedicated test file (tested only inline via `run_agent.py` flow)
- No tests for `run_agent.py` `build_structured_input()` or `run_rule_analysis()` as standalone functions
- No tests for the fallback flow when `LangGraphAgent` returns None
- No integration/E2E tests
