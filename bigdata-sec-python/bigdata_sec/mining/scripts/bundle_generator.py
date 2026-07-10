"""
Agent-bundle generator for SOC evidence compression.

Reads a PySpark DataFrame of diff events (from historical diff mining) and
generates agent-bundle JSON files — one per entity — that compress related
security events into a structured, LLM-friendly format (DD4).

Bundle Schema (design.md §3.3):
    {
      "bundle_id": "uuid",
      "task_id": "string",
      "source_index": "string",
      "entity": {"type": "ip|hostname|user", "value": "string"},
      "time_start": "ISO8601",
      "time_end": "ISO8601",
      "summary": "string",
      "statistics": {"event_count": int, "unique_dest_ips": int, ...},
      "timeline": [{"ts": "ISO8601", "index": "...", "event_type": "...", ...}]
    }

Design Decisions (DD4):
    - Entity aggregation is performed inside PySpark to avoid extra I/O round-trips.
    - Group-by priority: source.ip → host.name → auth.user (first non-null wins).
    - Adjacent events with the same (event_type, src_ip, dst_ip) within 60s are merged.
    - Single bundle capped at 100 events or ~10 KB; excess splits into multiple bundles.
"""

import hashlib
import json
import logging
import os
import uuid
from datetime import datetime, timezone
from typing import Any, Dict, Iterator, List, Optional, Tuple

logger = logging.getLogger(__name__)

# ---------------------------------------------------------------------------
# Constants
# ---------------------------------------------------------------------------

MAX_EVENTS_PER_BUNDLE = 100
"""Hard cap on the number of timeline entries in a single bundle."""

MAX_BUNDLE_SIZE_BYTES = 10 * 1024  # 10 KB
"""Soft cap on serialized bundle size — split if exceeded."""

DEDUP_WINDOW_SECONDS = 60
"""Merge adjacent events with identical (event_type, src_ip, dst_ip) within this window."""

# ---------------------------------------------------------------------------
# Entity resolution
# ---------------------------------------------------------------------------

ENTITY_PRIORITY_FIELDS = [
    ("source.ip", "ip"),
    ("host.name", "hostname"),
    ("auth.user", "user"),
]
"""
Ordered priority for entity resolution.
First non-null/empty field determines the entity type and value.
"""


def resolve_entity(record: Dict[str, Any]) -> Tuple[str, str]:
    """
    Determine the best entity identifier for a record.

    Returns ``(entity_type, entity_value)`` using the priority list.
    Falls back to ``("unknown", "unknown")`` if no entity field is found.
    """
    for field, etype in ENTITY_PRIORITY_FIELDS:
        val = record.get(field)
        if val and str(val).strip():
            return etype, str(val).strip()
    return "unknown", "unknown"


# ---------------------------------------------------------------------------
# Fingerprint / dedup helpers
# ---------------------------------------------------------------------------

def event_fingerprint(record: Dict[str, Any]) -> str:
    """Deterministic fingerprint for an event (used for dedup)."""
    parts = (
        str(record.get("event_type", "")),
        str(record.get("source.ip", "") or record.get("src_ip", "")),
        str(record.get("destination.ip", "") or record.get("dst_ip", "")),
    )
    return "|".join(parts)


def parse_ts(ts: Any) -> datetime:
    """Parse an ISO 8601 timestamp string into a datetime object."""
    if isinstance(ts, datetime):
        return ts
    if isinstance(ts, (int, float)):
        return datetime.fromtimestamp(ts, tz=timezone.utc)
    try:
        # Handle common ISO 8601 variants
        ts_str = str(ts).replace("Z", "+00:00")
        return datetime.fromisoformat(ts_str)
    except (ValueError, TypeError):
        return datetime(1970, 1, 1, tzinfo=timezone.utc)


def format_ts(dt: datetime) -> str:
    """Format a datetime as ISO 8601 UTC string."""
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


# ---------------------------------------------------------------------------
# Timeline dedup & merging
# ---------------------------------------------------------------------------

def merge_adjacent_events(timeline: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """
    Merge adjacent events with identical (event_type, src_ip, dst_ip) within
    the dedup window.

    When merging, the first event's timestamp is kept as ``ts``, a
    ``merged_count`` field is added, and the last event's timestamp is
    recorded as ``ts_end``.
    """
    if not timeline:
        return []

    # Sort by timestamp first
    sorted_tl = sorted(timeline, key=lambda e: parse_ts(e.get("ts", "")))

    merged: List[Dict[str, Any]] = []
    current = dict(sorted_tl[0])

    for evt in sorted_tl[1:]:
        if _is_adjacent_duplicate(current, evt):
            current["merged_count"] = current.get("merged_count", 1) + 1
            current["ts_end"] = evt.get("ts")
            # Keep the message from the first event (it's the representative sample)
        else:
            merged.append(current)
            current = dict(evt)
    merged.append(current)
    return merged


def _is_adjacent_duplicate(a: Dict[str, Any], b: Dict[str, Any]) -> bool:
    """Check if two events are adjacent duplicates (same type/src/dst, close in time)."""
    if (a.get("event_type") != b.get("event_type") and
            a.get("action") != b.get("action")):
        return False
    if (a.get("source.ip") or a.get("src_ip")) != (b.get("source.ip") or b.get("src_ip")):
        return False
    if (a.get("destination.ip") or a.get("dst_ip")) != (b.get("destination.ip") or b.get("dst_ip")):
        return False

    ts_a = parse_ts(a.get("ts", ""))
    ts_b = parse_ts(b.get("ts", ""))
    return abs((ts_b - ts_a).total_seconds()) <= DEDUP_WINDOW_SECONDS


# ---------------------------------------------------------------------------
# Statistics
# ---------------------------------------------------------------------------

def compute_statistics(timeline: List[Dict[str, Any]]) -> Dict[str, Any]:
    """Compute aggregate statistics from a timeline."""
    event_count = len(timeline)
    if event_count == 0:
        return {"event_count": 0, "unique_dest_ips": 0}

    unique_dst_ips: set = set()
    risk_levels: Dict[str, int] = {}
    index_types: set = set()

    for evt in timeline:
        dst = evt.get("destination.ip") or evt.get("dst_ip")
        if dst:
            unique_dst_ips.add(str(dst))
        rl = evt.get("risk_level")
        if rl:
            risk_levels[str(rl).upper()] = risk_levels.get(str(rl).upper(), 0) + 1
        idx = evt.get("index")
        if idx:
            index_types.add(str(idx))

    stats: Dict[str, Any] = {
        "event_count": event_count,
        "unique_dest_ips": len(unique_dst_ips),
    }
    if risk_levels:
        stats["by_risk"] = risk_levels
    if index_types:
        stats["index_types"] = sorted(index_types)
    return stats


# ---------------------------------------------------------------------------
# Bundle generation
# ---------------------------------------------------------------------------

def generate_bundles(
    diff_df: "DataFrame",  # noqa: F821 — forward ref; PySpark optional
    task_id: str,
    source_index: str,
    output_dir: str,
) -> int:
    """
    Group diff events by entity, deduplicate, and write bundle JSON files.

    Args:
        diff_df: PySpark DataFrame containing diff events.
        task_id: Hunting task identifier.
        source_index: ES index type the events came from.
        output_dir: Root output directory (``{output_dir}/{source_index}/bundles/``).

    Returns:
        Number of bundle files written.
    """
    rows = [row.asDict() for row in diff_df.collect()]
    return generate_bundles_from_dicts(rows, task_id, source_index, output_dir)


def generate_bundles_from_dicts(
    rows: List[Dict[str, Any]],
    task_id: str,
    source_index: str,
    output_dir: str,
) -> int:
    """
    Group diff events (as dicts) by entity, deduplicate, and write bundle JSON files.

    This is the pure-Python variant, usable both from PySpark (after
    ``.collect()``) and from standalone unit tests without a Spark context.

    Args:
        rows: List of event dictionaries from diff mining.
        task_id: Hunting task identifier.
        source_index: ES index type (e.g. "host", "network").
        output_dir: Root output directory.

    Returns:
        Number of bundle files written.
    """
    # -----------------------------------------------------------------------
    # 1. Group by entity
    # -----------------------------------------------------------------------
    entity_groups: Dict[Tuple[str, str], List[Dict[str, Any]]] = {}
    for rec in rows:
        etype, evalue = resolve_entity(rec)
        key = (etype, evalue)
        entity_groups.setdefault(key, []).append(rec)

    if not entity_groups:
        logger.info("No events to bundle.")
        return 0

    # -----------------------------------------------------------------------
    # 2. For each entity, deduplicate timeline and build bundle(s)
    # -----------------------------------------------------------------------
    bundle_count = 0
    output_path = os.path.join(output_dir, source_index, "bundles")
    os.makedirs(output_path, exist_ok=True)

    for (etype, evalue), events in entity_groups.items():
        # Build timeline entries
        raw_timeline = [_build_timeline_entry(evt) for evt in events]
        # Remove None entries (failed to build)
        raw_timeline = [t for t in raw_timeline if t is not None]
        # Sort by timestamp
        raw_timeline.sort(key=lambda t: t.get("ts", ""))
        # Merge adjacent duplicates
        merged_timeline = merge_adjacent_events(raw_timeline)

        if not merged_timeline:
            continue

        # -------------------------------------------------------------------
        # 3. Split into chunks (each ≤ MAX_EVENTS_PER_BUNDLE / ~10 KB)
        # -------------------------------------------------------------------
        chunks = _chunk_timeline(merged_timeline)

        for chunk_idx, chunk in enumerate(chunks):
            stats = compute_statistics(chunk)
            bundle_id = str(uuid.uuid4())

            ts_start = chunk[0]["ts"]
            ts_end = chunk[-1]["ts"]

            bundle: Dict[str, Any] = {
                "bundle_id": bundle_id,
                "task_id": task_id,
                "source_index": source_index,
                "entity": {"type": etype, "value": evalue},
                "time_start": ts_start,
                "time_end": ts_end,
                "summary": _build_summary(stats, etype, evalue),
                "statistics": stats,
                "timeline": chunk,
            }

            file_name = f"{bundle_id}.json"
            file_path = os.path.join(output_path, file_name)
            with open(file_path, "w") as f:
                json.dump(bundle, f, indent=2, ensure_ascii=False)
            bundle_count += 1

    logger.info(
        "Generated %d bundle(s) for index=%s task=%s → %s",
        bundle_count,
        source_index,
        task_id,
        output_path,
    )
    return bundle_count


# ---------------------------------------------------------------------------
# Internal helpers
# ---------------------------------------------------------------------------

def _build_timeline_entry(record: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """Normalize a raw event dict into a timeline entry."""
    ts = record.get("ts") or record.get("@timestamp") or record.get("timestamp")
    if not ts:
        return None

    entry: Dict[str, Any] = {
        "ts": format_ts(parse_ts(ts)),
        "index": record.get("index") or record.get("source_index", "unknown"),
        "event_type": record.get("event_type") or record.get("action", "unknown"),
        "source_ip": record.get("source.ip") or record.get("src_ip", ""),
        "destination_ip": record.get("destination.ip") or record.get("dst_ip", ""),
        "action": record.get("action") or record.get("auth.action", ""),
        "message": _truncate_message(
            record.get("message") or record.get("raw_log", ""), 200
        ),
    }

    # Preserve optional security fields
    for opt_field in ("host.name", "user_name", "auth.user",
                      "risk_level", "protocol", "file_path"):
        val = record.get(opt_field)
        if val:
            entry[opt_field.split(".")[-1]] = str(val)

    return entry


def _truncate_message(msg: str, max_len: int = 200) -> str:
    """Truncate a message to a maximum length for bundle compactness."""
    msg = str(msg).strip()
    if len(msg) <= max_len:
        return msg
    return msg[: max_len - 3] + "..."


def _chunk_timeline(
    timeline: List[Dict[str, Any]],
) -> List[List[Dict[str, Any]]]:
    """
    Split a timeline into chunks that respect both event count and byte size limits.

    Each chunk is guaranteed to have ≤ MAX_EVENTS_PER_BUNDLE events and
    a serialized size ≤ MAX_BUNDLE_SIZE_BYTES.
    """
    if not timeline:
        return []

    chunks: List[List[Dict[str, Any]]] = []
    current_chunk: List[Dict[str, Any]] = []

    for event in timeline:
        # Test if adding this event would exceed limits
        test_chunk = current_chunk + [event]
        if _exceeds_limits(test_chunk):
            if current_chunk:
                chunks.append(current_chunk)
            current_chunk = [event]
        else:
            current_chunk = test_chunk

    if current_chunk:
        chunks.append(current_chunk)

    return chunks


def _exceeds_limits(chunk: List[Dict[str, Any]]) -> bool:
    """Check if a chunk exceeds event count or byte size limits."""
    if len(chunk) > MAX_EVENTS_PER_BUNDLE:
        return True
    # Estimate serialized size efficiently (avoid full serialization per event)
    size_estimate = sum(
        len(json.dumps(e, ensure_ascii=False)) for e in chunk
    )
    return size_estimate > MAX_BUNDLE_SIZE_BYTES


def _build_summary(
    stats: Dict[str, Any],
    entity_type: str,
    entity_value: str,
) -> str:
    """Generate a human-readable summary line for the bundle."""
    count = stats.get("event_count", 0)
    by_risk = stats.get("by_risk", {})
    risk_str = ", ".join(
        f"{k}={v}" for k, v in sorted(by_risk.items())
    ) if by_risk else ""

    parts = [
        f"Entity {entity_type}={entity_value}: {count} event(s)",
    ]
    if risk_str:
        parts.append(f"[{risk_str}]")
    if stats.get("unique_dest_ips", 0) > 0:
        parts.append(f"targeting {stats['unique_dest_ips']} unique destination(s)")

    return " ".join(parts)


# ---------------------------------------------------------------------------
# Spark-compatible import guard
# ---------------------------------------------------------------------------

def _import_pyspark():
    """Lazy import to allow module import without PySpark installed."""
    import pyspark.sql  # noqa: F401
