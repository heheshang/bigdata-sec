#!/usr/bin/env python3
"""
PySpark script for historical diff mining using left_anti_join + Bloom Filter.

Usage:
    spark-submit --master local[2] mining_historical_diff.py \\
        --index host \\
        --es-hosts localhost:9200 \\
        --window-start 2026-07-10T00:00:00Z \\
        --window-end 2026-07-10T01:00:00Z \\
        --baseline-date 2026-07-09 \\
        --fingerprint-fields src_ip,event_type,host.name \\
        --output-dir /tmp/hdfs_data/bundles/test-task-001

Design (DD2):
    Bloom Filter pre-filtering reduces shuffle volume by eliminating
    baseline-known rows before the expensive left_anti_join.
    The BF is built from the baseline fingerprint column, broadcast to
    all executors, and applied as a UDF on the current-window DataFrame.
"""

import argparse
import json
import logging
import os
import sys
from datetime import datetime, timezone
from typing import List, Optional

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)
logger = logging.getLogger("mining_historical_diff")

# ---------------------------------------------------------------------------
# Bloom Filter utilities
# ---------------------------------------------------------------------------

try:
    from pybloom_live import BloomFilter as _PyBloomFilter

    HAS_PYBLOOM = True
except ImportError:
    _PyBloomFilter = None
    HAS_PYBLOOM = False


class FingerprintBloomFilter:
    """
    Bloom Filter wrapper for fingerprint pre-filtering.

    Uses pybloom-live if available, otherwise falls back to a hash-set.
    The set-based fallback has no false positives but consumes more memory
    — suitable for dev/testing; swap to pybloom-live for production.

    TODO(Incr2): Benchmark and tune false-positive rate; replace set
    fallback with pybloom-live for large baselines (>1M rows).
    """

    def __init__(self, capacity: int = 1_000_000, error_rate: float = 0.01):
        self._error_rate = error_rate
        if HAS_PYBLOOM:
            self._bf = _PyBloomFilter(capacity=capacity, error_rate=error_rate)
            logger.info(
                "BloomFilter: pybloom-live (capacity=%d, error_rate=%.3f)",
                capacity,
                error_rate,
            )
        else:
            self._bf = set()
            logger.info(
                "BloomFilter: set fallback (capacity=%d). "
                "Install pybloom-live for memory-efficient BF.",
                capacity,
            )

    def add(self, item: str) -> None:
        if isinstance(self._bf, set):
            self._bf.add(item)
        else:
            self._bf.add(item)

    def __contains__(self, item: str) -> bool:
        return item in self._bf


def build_bloom_filter(baseline_fingerprints: List[str]) -> FingerprintBloomFilter:
    """Construct a Bloom Filter from the baseline fingerprint list."""
    capacity = max(len(baseline_fingerprints) * 2, 1000)
    bf = FingerprintBloomFilter(capacity=capacity, error_rate=0.01)
    for fp in baseline_fingerprints:
        bf.add(fp)
    logger.info(
        "BloomFilter built: %d fingerprints loaded, capacity=%d",
        len(baseline_fingerprints),
        capacity,
    )
    return bf


# ---------------------------------------------------------------------------
# Spark helper
# ---------------------------------------------------------------------------

def _build_spark(app_name: str = "MiningHistoricalDiff") -> "SparkSession":  # noqa: F821
    """Create or get a SparkSession with ES connector configured."""
    try:
        from pyspark.sql import SparkSession
    except ImportError:
        print("[FATAL] PySpark is not installed. Run: pip install pyspark")
        sys.exit(1)

    es_nodes = os.environ.get("ES_HOSTS", "localhost:9200")
    return (
        SparkSession.builder.appName(app_name)
        .config("spark.es.nodes", es_nodes)
        .config("spark.es.nodes.wan.only", "true")
        .config("spark.serializer", "org.apache.spark.serializer.KryoSerializer")
        .config("spark.sql.adaptive.enabled", "true")
        .getOrCreate()
    )


# ---------------------------------------------------------------------------
# Core diff logic
# ---------------------------------------------------------------------------

def compute_diff(
    spark: "SparkSession",  # noqa: F821
    index: str,
    es_hosts: str,
    window_start: str,
    window_end: str,
    baseline_date: str,
    fingerprint_fields: List[str],
    output_dir: str,
    base_path: str = "/data/sec",
) -> Optional[int]:
    """
    Execute the historical diff mining pipeline.

    1. Read current window from ES
    2. Read baseline Parquet for the given date
    3. Build Bloom Filter on baseline fingerprints
    4. Pre-filter current data with BF (UDF) — reduces shuffle volume
    5. left_anti_join to find genuinely new events
    6. Write result Parquet to ``{output_dir}/{index}/diff/``

    Returns the row count of the diff, or ``None`` if the pipeline failed.
    """
    from pyspark.sql import functions as F
    from pyspark.sql.types import StringType

    # -----------------------------------------------------------------------
    # 1. Read current window from Elasticsearch
    # -----------------------------------------------------------------------
    logger.info("Reading current window from ES index sec-%s-* ...", index)
    df_current = (
        spark.read.format("es")
        .option("es.nodes", es_hosts)
        .option("es.resource", f"sec-{index}-*/_doc")
        .option("es.query", json.dumps({
            "range": {
                "@timestamp": {
                    "gte": window_start,
                    "lte": window_end,
                }
            }
        }))
        .load()
    )
    current_count = df_current.count()
    logger.info("Current window: %d rows", current_count)
    if current_count == 0:
        logger.warning("No data in current window for index=%s", index)
        return 0

    # Build fingerprint expression — concatenate fingerprint fields with "|"
    fingerprint_expr = F.concat_ws("|", *[
        F.col(f).cast(StringType()) for f in fingerprint_fields
    ])
    df_current = df_current.withColumn("_fingerprint", fingerprint_expr)

    # -----------------------------------------------------------------------
    # 2. Read baseline Parquet
    # -----------------------------------------------------------------------
    baseline_path = f"{base_path}/baseline/{index}/dt={baseline_date}"
    logger.info("Reading baseline from: %s", baseline_path)

    try:
        df_baseline = spark.read.parquet(baseline_path)
        baseline_count = df_baseline.count()
        logger.info("Baseline loaded: %d rows", baseline_count)
    except Exception as exc:
        logger.warning(
            "Baseline path '%s' not found or unreadable: %s. "
            "Treating ALL current-window data as new.",
            baseline_path,
            exc,
        )
        # All current data is new — write it out directly
        df_result = df_current.drop("_fingerprint")
        _write_diff(df_result, output_dir, index)
        return current_count

    # Build fingerprint column on baseline
    df_baseline = df_baseline.withColumn("_fingerprint", fingerprint_expr)

    # -----------------------------------------------------------------------
    # 3. Build Bloom Filter from baseline
    # -----------------------------------------------------------------------
    baseline_fps = [
        row["_fingerprint"]
        for row in df_baseline.select("_fingerprint").distinct().collect()
    ]
    logger.info("Baseline distinct fingerprints: %d", len(baseline_fps))

    bloom = build_bloom_filter(baseline_fps)

    # Broadcast the Bloom Filter for UDF use
    broadcast_bf = spark.sparkContext.broadcast(bloom)

    # -----------------------------------------------------------------------
    # 4. Pre-filter current data with Bloom Filter UDF
    # -----------------------------------------------------------------------
    def bf_filter_udf(fingerprint: Optional[str]) -> bool:
        """Return True if the fingerprint is NOT in the Bloom Filter (i.e. new)."""
        if fingerprint is None:
            return True  # null fingerprint → cannot match baseline → keep
        bf = broadcast_bf.value
        return fingerprint not in bf

    bf_filter = F.udf(bf_filter_udf, "boolean")

    df_candidates = df_current.filter(bf_filter(F.col("_fingerprint")))
    candidate_count = df_candidates.count()
    logger.info(
        "After BF pre-filter: %d / %d rows remain (%.1f%% eliminated)",
        candidate_count,
        current_count,
        (1 - candidate_count / max(current_count, 1)) * 100,
    )

    # -----------------------------------------------------------------------
    # 5. left_anti_join — eliminate remaining false positives
    # -----------------------------------------------------------------------
    df_new = df_candidates.join(
        df_baseline.select("_fingerprint"),
        on=["_fingerprint"],
        how="left_anti",
    )
    new_count = df_new.count()
    bf_fp = candidate_count - new_count
    logger.info(
        "Diff result: %d new events (BF false positives eliminated: %d)",
        new_count,
        bf_fp,
    )

    if new_count == 0:
        logger.info("No new events found. Skipping output write.")
        return 0

    # -----------------------------------------------------------------------
    # 6. Write output
    # -----------------------------------------------------------------------
    df_result = df_new.drop("_fingerprint")
    _write_diff(df_result, output_dir, index)
    return new_count


def _write_diff(df: "DataFrame", output_dir: str, index: str) -> None:  # noqa: F821
    """Write the diff DataFrame as Parquet to the output path."""
    output_path = f"{output_dir}/{index}/diff/"
    logger.info("Writing diff to: %s", output_path)
    df.write.mode("overwrite").parquet(output_path)
    logger.info("Diff written: %d rows → %s", df.count(), output_path)


# ---------------------------------------------------------------------------
# CLI
# ---------------------------------------------------------------------------

def parse_args(argv: Optional[List[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Historical diff mining — find new events via left_anti_join + BF",
    )
    parser.add_argument(
        "--index", required=True,
        help="ES index type (host, network, app, audit, auth)",
    )
    parser.add_argument(
        "--es-hosts", default="localhost:9200",
        help="Elasticsearch nodes (comma-separated, default localhost:9200)",
    )
    parser.add_argument(
        "--window-start", required=True,
        help="Window start ISO8601 (e.g. 2026-07-10T00:00:00Z)",
    )
    parser.add_argument(
        "--window-end", required=True,
        help="Window end ISO8601 (e.g. 2026-07-10T01:00:00Z)",
    )
    parser.add_argument(
        "--baseline-date", required=True,
        help="Baseline snapshot date YYYY-MM-DD (e.g. 2026-07-09)",
    )
    parser.add_argument(
        "--fingerprint-fields",
        required=True,
        help="Comma-separated field names used as dedup fingerprint "
             "(e.g. src_ip,event_type,host.name)",
    )
    parser.add_argument(
        "--base-path", default="/data/sec",
        help="HDFS base path (default /data/sec)",
    )
    parser.add_argument(
        "--output-dir", required=True,
        help="Output directory for diff results "
             "(e.g. /data/bundles/<task_id>)",
    )
    parser.add_argument(
        "--app-name", default="MiningHistoricalDiff",
        help="Spark app name",
    )
    return parser.parse_args(argv)


def main(argv: Optional[List[str]] = None) -> int:
    args = parse_args(argv)
    fingerprint_fields = [f.strip() for f in args.fingerprint_fields.split(",")]
    if not fingerprint_fields:
        logger.error("At least one fingerprint field is required")
        return 1

    spark = _build_spark(app_name=args.app_name)
    try:
        row_count = compute_diff(
            spark=spark,
            index=args.index,
            es_hosts=args.es_hosts,
            window_start=args.window_start,
            window_end=args.window_end,
            baseline_date=args.baseline_date,
            fingerprint_fields=fingerprint_fields,
            output_dir=args.output_dir,
            base_path=args.base_path,
        )
    except Exception as exc:
        logger.exception("Diff pipeline failed: %s", exc)
        return 2
    finally:
        spark.stop()

    if row_count is None:
        return 2  # Pipeline failure
    if row_count == 0:
        print("[OK] No new events found.")
    else:
        print(f"[OK] {row_count} new events written to {args.output_dir}/{args.index}/diff/")
    return 0


if __name__ == "__main__":
    sys.exit(main())
