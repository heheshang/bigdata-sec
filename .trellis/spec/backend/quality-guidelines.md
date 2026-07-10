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

---

## Testing Requirements

<!-- What level of testing is expected -->

(To be filled by the team)

---

## Code Review Checklist

<!-- What reviewers should check -->

(To be filled by the team)
