# Research: Bloom Filter TODO & Optimization Scope

- **Query**: Search for `TODO(Incr2)` markers and understand planned Bloom Filter optimizations in `mining_historical_diff.py`
- **Scope**: Internal
- **Date**: 2026-07-10

## Findings

### 1. The TODO Marker

A single `TODO(Incr2)` exists at line 57 in `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py`:

```python
TODO(Incr2): Benchmark and tune false-positive rate; replace set
fallback with pybloom-live for large baselines (>1M rows).
```

### 2. Current Implementation Summary

The `FingerprintBloomFilter` class (lines 49-86) has two modes:

| Mode | Condition | Storage | Memory | False Positives |
|---|---|---|---|---|
| `pybloom-live` | `HAS_PYBLOOM = True` | Probabilistic Bloom Filter | Low (bitset) | Configurable (default 1%) |
| Set fallback | `pybloom-live` not installed | Python `set()` | High (full objects) | Zero |

The fallback loads ALL distinct fingerprints into memory as Python strings. For baselines >1M rows, this is problematic.

### 3. Detailed Optimization Scope

Based on code analysis, the following dimensions need tuning:

#### A. False-Positive Rate (error_rate)
- **Current**: Hardcoded `error_rate=0.01` (1%) at line 62 and 91
- **Impact**: Higher error_rate → smaller bitset → less memory → more false positives → more rows survive BF filter → more work for `left_anti_join`
- **Trade-off**: Need to benchmark against real data volumes to find optimal rate
- **Expected range**: `0.001` (0.1%) to `0.05` (5%)

#### B. Capacity Calculation
- **Current**: `capacity = max(len(baseline_fingerprints) * 2, 1000)` at line 90
- **Analysis**: `* 2` multiplier is conservative (ensures actual load never exceeds 50% of capacity, which keeps FP rate close to configured value)
- **Could tune**: Adjust multiplier based on row count ranges (e.g., `* 3` for <100K, `* 1.5` for >10M)

#### C. Eliminate Set Fallback
- **Current**: Falls back to Python `set()` when `pybloom-live` is not installed
- **Pain point**: For 1M+ fingerprints, each fingerprint string (50-100 chars) uses ~100+ bytes in a set → 100MB+ memory, plus serialization overhead for broadcast
- **Goal**: Make `pybloom-live` mandatory for production and remove the `set` fallback

#### D. Broadcast Serialization Performance
- **Current**: `spark.sparkContext.broadcast(bloom)` at line 222
- **Issue**: `FingerprintBloomFilter` wraps either a `set` or a `pybloom_live.BloomFilter`. Python object serialization for broadcast can be slow
- **Could optimize**: Implement `__getstate__`/`__setstate__` for efficient pickling

#### E. UDF Performance
- **Current**: `bf_filter_udf` at line 227 is a Python UDF
- **Issue**: Python UDFs incur serialization overhead per row
- **Could consider**: Convert to PySpark UDF with optimized return path, or use `rdd.mapPartitions` for batch checking

#### F. Benchmark Framework
- **Currently missing**: No benchmark harness or test datasets
- **Needed**: Script to generate synthetic baselines of varying sizes (100K, 1M, 10M, 50M) and measure:
  - BF build time
  - BF memory usage (before/after broadcast)
  - BF throughput (rows/sec through UDF)
  - False positive rate vs actual FP rate

### 4. Execution Flow Map

```
Step 3: build_bloom_filter(baseline_fingerprints)
         ↓ collects all fingerprints to driver (potential OOM)
         ↓ constructs BF or set
         ↓
Step 4: spark.sparkContext.broadcast(bloom)
         ↓ serializes to all executors
         ↓
        bf_filter_udf applied per row
         ↓ fingerprints NOT in BF → candidate rows
         ↓
Step 5: left_anti_join eliminates BF false positives
```

### 5. Files Found

| File | Line(s) | Description |
|---|---|---|
| `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py` | 57 | `TODO(Incr2)` marker |
| `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py` | 40-46 | `pybloom-live` import & error handling |
| `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py` | 49-86 | `FingerprintBloomFilter` class |
| `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py` | 88-99 | `build_bloom_filter()` function |
| `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py` | 213-222 | BF construction & broadcast |
| `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py` | 227-236 | BF UDF application |
| `bigdata-sec-python/bigdata_sec/mining/scripts/mining_historical_diff.py` | 248-253 | `left_anti_join` to eliminate false positives |

### 6. Related Files

| File | Description |
|---|---|
| `bigdata-sec-python/bigdata_sec/mining/scripts/bundle_generator.py` | Also uses `event_fingerprint()` — same fingerprinting approach |
| `bigdata-sec-python/requirements.txt` | May need `pybloom-live` added |

## Caveats / Not Found

- No benchmark data or test fixtures exist for BF tuning
- The `set` fallback currently has **no memory guard** — a 10M-row baseline with 100-char fingerprints would consume ~1GB on the driver just in BF construction
- `bundle_generator.py` has its own `event_fingerprint()` function (line 84) — fingerprint logic is not shared, which could lead to drift. Consider unifying fingerprint computation
