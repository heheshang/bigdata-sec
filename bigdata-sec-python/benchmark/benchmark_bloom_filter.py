#!/usr/bin/env python3
"""
Bloom Filter Performance Benchmark.

Measures build time, memory usage, throughput, and actual false-positive
rate across configurable sizes and error rates.

Usage:
    # Quick smoke test
    python benchmark_bloom_filter.py --sizes 1000,10000 --error-rates 0.01

    # Full benchmark
    python benchmark_bloom_filter.py --sizes 100K,1M,10M --error-rates 0.001,0.01,0.05

    # CSV output
    python benchmark_bloom_filter.py --sizes 1000,10000 --error-rates 0.01 --csv

Output (human-readable):
    Bloom Filter Benchmark Report
    ═══════════════════════════════
    Baseline Size: 1,000,000 rows | Error Rate: 0.01

    Build Time:      2.34s
    Memory (Driver): 12.4 MB
    Memory (Broadcast): 14.1 MB
    Throughput:      1,234,567 rows/s
    Actual FP Rate:  0.0098

Output (CSV):
    size,error_rate,build_time_s,memory_mb,broadcast_mb,throughput_rows_s,actual_fp_rate
"""

import argparse
import base64
import csv
import io
import math
import random
import sys
import time
from typing import Any, Dict, List, Optional, Tuple

# Ensure pybloom-live is available
try:
    from pybloom_live import BloomFilter as PyBloomFilter
except ImportError:
    print("[FATAL] pybloom-live is required. Install: pip install pybloom-live")
    sys.exit(1)

# ---------------------------------------------------------------------------
# Utilities
# ---------------------------------------------------------------------------

random.seed(42)

_SIZES: Dict[str, int] = {
    "100": 100,
    "1K": 1_000,
    "10K": 10_000,
    "100K": 100_000,
    "1M": 1_000_000,
    "10M": 10_000_000,
}


def _parse_size(val: str) -> int:
    """Parse human-readable size strings like '100K', '1M', '1000'."""
    val = val.strip().upper()
    if val in _SIZES:
        return _SIZES[val]
    if val.endswith("M"):
        return int(float(val[:-1]) * 1_000_000)
    if val.endswith("K"):
        return int(float(val[:-1]) * 1_000)
    return int(val)


def _approx_mb(obj: Any) -> float:
    """Approximate memory usage of an object in MB (via sys.getsizeof)."""
    try:
        return sys.getsizeof(obj) / (1024 * 1024)
    except Exception:
        return 0.0


def _generate_fingerprints(count: int) -> List[str]:
    """Generate *count* unique fingerprint strings."""
    seen: set = set()
    result: List[str] = []
    while len(result) < count:
        fp = f"{random.randint(0, 2**32):08x}|{random.randint(0, 2**32):08x}"
        if fp not in seen:
            seen.add(fp)
            result.append(fp)
    return result


def _actual_fp_rate(
    bf: PyBloomFilter,
    items_in: List[str],
    probe_count: int = 10_000,
) -> float:
    """Estimate the actual false-positive rate of a Bloom Filter.

    Probes *probe_count* random items NOT in the filter and counts
    how many are (incorrectly) reported as present.
    """
    in_set = set(items_in)
    false_positives = 0
    probes = 0
    while probes < probe_count:
        candidate = f"{random.randint(0, 2**32):08x}|{random.randint(0, 2**32):08x}"
        if candidate in in_set:
            continue
        if candidate in bf:
            false_positives += 1
        probes += 1
    return false_positives / probe_count


# ---------------------------------------------------------------------------
# Benchmark runner
# ---------------------------------------------------------------------------

def run_single(size: int, error_rate: float) -> Dict[str, Any]:
    """Run a single benchmark for the given *size* and *error_rate*.

    Returns a dictionary with all measured metrics.
    """
    items = _generate_fingerprints(size)

    # --- Build Time ---
    t0 = time.perf_counter()
    bf = PyBloomFilter(capacity=size, error_rate=error_rate)
    for item in items:
        bf.add(item)
    t1 = time.perf_counter()
    build_time = t1 - t0

    # --- Memory ---
    memory_mb = _approx_mb(bf)

    # --- Serialized size (broadcast) ---
    buf = io.BytesIO()
    bf.tofile(buf)
    serialized = base64.b64encode(buf.getvalue()).decode("ascii")
    broadcast_mb = len(serialized) / (1024 * 1024)

    # --- Throughput ---
    throughput = size / build_time if build_time > 0 else float("inf")

    # --- Actual FP Rate ---
    fp_rate = _actual_fp_rate(bf, items, probe_count=min(10_000, max(1000, size // 10)))

    return {
        "size": size,
        "error_rate": error_rate,
        "build_time_s": round(build_time, 4),
        "memory_mb": round(memory_mb, 2),
        "broadcast_mb": round(broadcast_mb, 2),
        "throughput_rows_s": round(throughput, 0),
        "actual_fp_rate": round(fp_rate, 6),
    }


# ---------------------------------------------------------------------------
# Report output
# ---------------------------------------------------------------------------

def _print_human(results: List[Dict[str, Any]]) -> None:
    """Print a human-readable benchmark report."""
    for r in results:
        size_str = f"{r['size']:,}"
        print("Bloom Filter Benchmark Report")
        print("═" * 35)
        print(f"Baseline Size: {size_str} rows | Error Rate: {r['error_rate']}")
        print()
        print(f"Build Time:      {r['build_time_s']:<8.2f}s")
        print(f"Memory (Driver):   {r['memory_mb']:<8.1f} MB")
        print(f"Memory (Broadcast): {r['broadcast_mb']:<8.1f} MB")
        print(f"Throughput:      {r['throughput_rows_s']:<10,.0f} rows/s")
        print(f"Actual FP Rate:  {r['actual_fp_rate']:<10.4f}")
        print()


def _print_csv(results: List[Dict[str, Any]]) -> None:
    """Print results in CSV format."""
    writer = csv.DictWriter(
        sys.stdout,
        fieldnames=[
            "size", "error_rate", "build_time_s", "memory_mb",
            "broadcast_mb", "throughput_rows_s", "actual_fp_rate",
        ],
    )
    writer.writeheader()
    for r in results:
        writer.writerow(r)


# ---------------------------------------------------------------------------
# CLI
# ---------------------------------------------------------------------------

def parse_args(argv: Optional[List[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Bloom Filter Performance Benchmark",
    )
    parser.add_argument(
        "--sizes", type=str, default="1000,10000,100000",
        help="Comma-separated list of baseline sizes "
             "(e.g. '100K,1M,10M' or '1000,10000') (default: 1000,10000,100000)",
    )
    parser.add_argument(
        "--error-rates", type=str, default="0.01",
        help="Comma-separated list of error rates "
             "(e.g. '0.001,0.01,0.05') (default: 0.01)",
    )
    parser.add_argument(
        "--csv", action="store_true",
        help="Output in CSV format instead of human-readable",
    )
    return parser.parse_args(argv)


def main(argv: Optional[List[str]] = None) -> int:
    args = parse_args(argv)

    sizes = [_parse_size(s.strip()) for s in args.sizes.split(",")]
    error_rates = [float(e.strip()) for e in args.error_rates.split(",")]

    results: List[Dict[str, Any]] = []
    for size in sizes:
        for er in error_rates:
            print(f"[BENCH] size={size:,}, error_rate={er}", file=sys.stderr)
            result = run_single(size, er)
            results.append(result)

    if args.csv:
        _print_csv(results)
    else:
        _print_human(results)

    return 0


if __name__ == "__main__":
    sys.exit(main())
