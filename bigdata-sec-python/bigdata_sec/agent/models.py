from dataclasses import dataclass, field
from typing import List, Optional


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


@dataclass
class TruncationStats:
    total_received: int
    after_dedup: int
    by_risk: dict
    after_truncation: int
    high_risk_lost: int


@dataclass
class StructuredInput:
    task_id: int
    index_type: str
    time_range: tuple
    total_events: int
    events: List[SecurityEvent]
    truncation_stats: Optional[TruncationStats] = None
    cross_index_correlation: Optional[dict] = None