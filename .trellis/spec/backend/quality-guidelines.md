# Quality Guidelines

> Code quality standards for backend development.

---

## Overview

<!--
Document your project's quality standards here.

Questions to answer:
- What patterns are forbidden?
- What linting rules do you enforce?
- What are your testing requirements?
- What code review standards apply?
-->

(To be filled by the team)

---

## Forbidden Patterns

<!-- Patterns that should never be used and why -->

(To be filled by the team)

---

## Required Patterns

### PySpark String-Annotation Forward References

When writing PySpark scripts that define functions accepting Spark types (`DataFrame`, `SparkSession`), use string annotations to avoid forcing PySpark installation at import time:

```python
from typing import Optional

def compute_diff(
    spark: "SparkSession",        # string annotation — no import-time PySpark
    index: str,
    ...
) -> Optional[int]:
    from pyspark.sql import SparkSession  # lazy import inside function
    ...
```

**Why**: PySpark is a heavy dependency (~500MB). Code that imports the module (e.g., for CLI parsing or unit testing) should not force PySpark to be installed. Suppress `F821` with `# noqa: F821` on the annotation line when the forward reference is intentional.

**Pattern from**: `bigdata_sec/mining/scripts/mining_historical_diff.py`

### Gzip-or-Plain Transparent File Reading

When reading evidence/bundle files that may be either plain JSON or GZIP-compressed JSON, attempt GZIP decompression first with a fallback to plain reading:

```java
try (InputStream is = new GZIPInputStream(new FileInputStream(file))) {
    // read as gzip
} catch (IOException e) {
    // not gzip — read as plain
    try (InputStream is = new FileInputStream(file)) {
        // read as plain
    }
}
```

**Why**: The same service may receive bundles in either format depending on the pipeline stage. A single reader handles both transparently.

**Pattern from**: `PythonAgentClient.readEvidence()`

### Bloom Filter Serialization for Spark Broadcast

When using `pybloom-live` Bloom Filters with Spark `broadcast()`, implement `__getstate__`/`__setstate__` using `to_base64()` / `from_base64()` to avoid Python pickling the entire internal bit array:

```python
class FingerprintBloomFilter:
    def __getstate__(self):
        return self._bf.to_base64()

    def __setstate__(self, state):
        from pybloom_live import BloomFilter as _PyBloomFilter
        self._bf = _PyBloomFilter.from_base64(state)
```

**Why**: Default pickle serializes the full `_BloomFilter` C extension struct, which can be slow and fragile across executor JVM boundaries. Base64 encoding produces a compact string that Spark can handle efficiently.

**Pattern from**: `mining_historical_diff.py:FingerprintBloomFilter`

### Bloom Filter Production Enforcement

Bloom Filter code MUST use `pybloom-live` as the only runtime implementation. Do NOT fall back to Python `set()`:

```python
HAS_PYBLOOM: bool = False
try:
    from pybloom_live import BloomFilter as _PyBloomFilter
    HAS_PYBLOOM = True
except ImportError:
    pass

class FingerprintBloomFilter:
    def __init__(self, capacity: int = 1_000_000, error_rate: float = 0.01):
        if not HAS_PYBLOOM:
            raise RuntimeError(
                "pybloom-live is required for production. "
                "Install: pip install pybloom-live"
            )
```

**Why**: `set()` containment for >1M rows causes OOM. `pybloom-live` uses a compact bit array with deterministic memory footprint.

**Exception**: Allow `set()` fallback only when `_PYTEST_SESSION` env var is set, for unit testing without heavy dependencies.

**Pattern from**: `mining_historical_diff.py:FingerprintBloomFilter`

### Dynamic Bloom Filter Capacity

Compute BF capacity based on row count to balance false-positive rate vs memory:

```python
def _compute_capacity(row_count: int) -> int:
    if row_count < 100_000:
        return max(row_count * 3, 1000)
    elif row_count < 1_000_000:
        return row_count * 2
    else:
        return row_count * 1
```

**Why**: A single capacity multiplier doesn't work well across all data volumes. Small baselines (<100K) need 3× overhead for accuracy; medium baselines (<1M) work with 2×; large baselines (1M+) must use 1× to stay within executor memory limits.

**Pattern from**: `mining_historical_diff.py:_compute_capacity`

---

### .env Configuration for LLM API Access

When configuring LLM API access for Python scripts, use the following environment variable convention loaded via `python-dotenv`:

```env
# bigdata-sec-python/.env
LLM_API_KEY=sk-your-key-here
LLM_MODEL=deepseek-v4-flash
LLM_BASE_URL=https://api.deepseek.com/anthropic
```

**Convention**:
- Use `LLM_API_KEY` as the primary env var name (not model-specific names like `DEEPSEEK_API_KEY` or `ANTHROPIC_API_KEY`)
- The `.env` file should be loaded at the entry point (`run_agent.py:main()`), not in individual modules
- Backward compatibility: `LLM_API_KEY` > `DEEPSEEK_API_KEY` > `ANTHROPIC_API_KEY`
- Never hardcode API keys in source code
- `.env` is gitignored; use `.env.example` as a template

**Why**: Unified env vars mean the agent code doesn't need to know which LLM provider is behind the API. Switching providers only requires changing `.env`, not code.

**Pattern from**: `bigdata_sec/agent/langgraph_agent.py:_build_llm()`

### LangGraph Multi-Agent Orchestration

When orchestrating multiple LLM agents in a sequential pipeline, use LangGraph `StateGraph` with typed state:

```python
from typing import TypedDict
from langgraph.graph import StateGraph, START, END

class AgentState(TypedDict):
    input_field: str
    intermediate_result: str
    final_output: dict

builder = StateGraph(AgentState)
builder.add_node("node_a", node_a_func)
builder.add_node("node_b", node_b_func)
builder.add_edge(START, "node_a")
builder.add_edge("node_a", "node_b")
builder.add_edge("node_b", END)
graph = builder.compile()
result = graph.invoke(initial_state)
```

**Best Practices**:
- Each node function receives `state: AgentState` and returns a partial state dict
- Nodes check `state.get("error")` and short-circuit on prior failure
- Use `ChatOpenAI` from `langchain_openai` for OpenAI-compatible APIs (including DeepSeek)
- Wrap `graph.invoke()` in try/except and return `None` on failure for caller-level fallback
- Mock `ChatOpenAI` at class level in tests (`patch("bigdata_sec.agent.langgraph_agent.ChatOpenAI")`)

**Why**: LangGraph provides explicit state management, conditional edges, checkpointing, and streaming — all without manual retry/state-passing boilerplate.

**Pattern from**: `bigdata_sec/agent/langgraph_agent.py`

### Python Dotenv Loading Convention

Always load `.env` from the project root (`bigdata-sec-python/.env`) using an absolute path at the entry point:

```python
from dotenv import load_dotenv
import os

load_dotenv(os.path.join(os.path.dirname(__file__), "..", "..", ".env"))
```

**Why**: Individual modules calling `load_dotenv()` with no path argument relies on CWD, which breaks when the script is called from a different directory (e.g., via Java `ProcessBuilder`).

**Anti-pattern** (do NOT do this in library modules):
```python
from dotenv import load_dotenv
load_dotenv()  # depends on CWD — breaks when called from other dirs
```

**Pattern from**: `bigdata_sec/agent/run_agent.py:main()`

### Gotcha: Don't Accept Parameters You Don't Use

When a method accepts a parameter, use it — or remove it. A parameter that's accepted but silently ignored:
- Misleads callers into thinking they're getting scoped behavior
- Hides bugs (e.g., data filtered by taskConfigId only when it should be per-index)
- Breeds dead code that's hard to detect

**Example**: `DeltaMiningTracker.getLastRun(String index, Long taskConfigId)` accepted `index` but the SQL query only filtered by `taskConfigId`. The `task_execution` table already stored `index_type`, so the fix was to normalize the ES wildcard (`sec-host-*` → `host`) and add it to the WHERE clause.

```java
// Before: index accepted but ignored
public Instant findLastSuccessDeltaCursor(Long taskConfigId) {
    String sql = "SELECT es_delta_cursor FROM task_execution " +
                 "WHERE task_config_id = ? AND status = 'SUCCESS' ...";
    return jdbc.query(sql, ..., taskConfigId);
}

// After: index normalized and used in filter
public Instant findLastSuccessDeltaCursor(String index, Long taskConfigId) {
    String indexType = index.replaceAll("^sec-|-\\*$", "");
    String sql = "SELECT es_delta_cursor FROM task_execution " +
                 "WHERE task_config_id = ? AND index_type = ? AND status = 'SUCCESS' ...";
    return jdbc.query(sql, ..., taskConfigId, indexType);
}
```

**Why**: Silent parameter omission causes subtle data correctness bugs — the cursor might be from a different index pattern than the one being queried.

**Pattern from**: `DeltaMiningRepository.findLastSuccessDeltaCursor()`

---

### Java JDBC Service-Repository Pattern

All JDBC database operations in Java MUST go through the corresponding Service + Repository layers. Direct JDBC calls from controllers, agents, or other higher-level components are forbidden.

**Why**: Centralizing database access in Repository classes with Service-layer orchestration provides:
- Consistent transaction management and connection handling
- Single point of change for query optimization or dialect migration
- Testability — Services and Repositories can be mocked independently
- Auditability — all data access flows through a predictable call chain

**Convention**:
```
Controller → Service → Repository → JDBC (JdbcTemplate / NamedParameterJdbcTemplate)
```

**Pattern from**: All backend modules under `bigdata-sec-core/`

**Example**:
```java
// Correct: Controller calls Service, Service calls Repository
@Service
public class TaskConfigService {
    private final TaskConfigRepository taskConfigRepository;
    
    public TaskConfig getById(Long id) {
        return taskConfigRepository.findById(id);
    }
}

@Repository
public class TaskConfigRepository {
    private final NamedParameterJdbcTemplate jdbcTemplate;
    
    public TaskConfig findById(Long id) {
        String sql = "SELECT * FROM task_config WHERE id = :id";
        return jdbcTemplate.queryForObject(sql, Map.of("id", id), new TaskConfigRowMapper());
    }
}
```

**Anti-pattern** (do NOT do this):
```java
// Wrong: Controller directly using JdbcTemplate
@RestController
public class TaskController {
    @Autowired
    private NamedParameterJdbcTemplate jdbcTemplate;  // FORBIDDEN
    
    @GetMapping("/task/{id}")
    public TaskConfig getTask(@PathVariable Long id) {
        String sql = "SELECT * FROM task_config WHERE id = ?";
        return jdbcTemplate.queryForObject(sql, new Object[]{id}, new TaskConfigRowMapper());
    }
}
```

---


## Testing Requirements

<!-- What level of testing is expected -->

(To be filled by the team)

---

## Code Review Checklist

<!-- What reviewers should check -->

(To be filled by the team)
