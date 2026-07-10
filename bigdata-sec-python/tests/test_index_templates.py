"""
Tests for ES index template JSON files in bigdata-sec-es/mappings/.

Verifies:
    - All JSON files are valid and parseable
    - Common fields present on every template
    - dynamic: strict is set
    - ILM / shard configuration is correct
    - auth_log.json does NOT contain ECS dotted fields
"""

import json
import os
import glob
import pytest

# Path to mappings directory (relative to project root)
MAPPINGS_DIR = os.path.abspath(
    os.path.join(os.path.dirname(__file__), "..", "..", "bigdata-sec-es", "mappings")
)

# Required common fields for ALL templates
REQUIRED_COMMON_FIELDS = [
    "@timestamp",
    "event_type",
    "risk_level",
    "device_id",
    "raw_log",
]

# Intersection 公共字段（不一定全部索引都需要，但至少需要通用字段）
# Common field types for verification
COMMON_FIELD_TYPES = {
    "@timestamp": "date",
    "event_type": "keyword",
    "risk_level": "keyword",
    "device_id": "keyword",
    "raw_log": "text",
}

# ILM expected settings
EXPECTED_ILM_POLICY = "security-lifecycle"

# Templates that should have 5 shards (high traffic)
HIGH_SHARD_TEMPLATES = {"network_log.json", "dns_log.json", "firewall_log.json", "cloud_log.json"}

# ECS dotted fields that must NOT appear in auth_log.json
AUTH_ECS_DOTTED_FIELDS = [
    "event.type",
    "source.ip",
    "destination.ip",
    "host.name",
    "auth.action",
    "auth.user",
    "auth.method",
    "auth.result",
    "auth.mfa_type",
]


def _load_mappings():
    """Load all mapping JSON files from the mappings directory."""
    if not os.path.isdir(MAPPINGS_DIR):
        pytest.skip(f"Mappings directory not found: {MAPPINGS_DIR}")
    pattern = os.path.join(MAPPINGS_DIR, "*.json")
    files = sorted(glob.glob(pattern))
    assert len(files) > 0, f"No JSON files found in {MAPPINGS_DIR}"
    return files


@pytest.fixture(params=_load_mappings(), ids=lambda p: os.path.basename(p))
def mapping_file(request):
    """Fixture that yields each mapping JSON file path."""
    return request.param


@pytest.fixture
def mapping_data(mapping_file):
    """Fixture that parses a mapping JSON and returns (filename, data)."""
    with open(mapping_file, "r") as f:
        data = json.load(f)
    return os.path.basename(mapping_file), data


# ---------------------------------------------------------------------------
# Basic structure tests
# ---------------------------------------------------------------------------

def test_json_is_valid(mapping_file):
    """All mapping files must be valid JSON."""
    with open(mapping_file, "r") as f:
        data = json.load(f)
    assert data is not None


def test_top_level_structure(mapping_data):
    """Each mapping must have index_patterns and template keys."""
    filename, data = mapping_data
    assert "index_patterns" in data, f"{filename} missing index_patterns"
    assert "template" in data, f"{filename} missing template"
    assert isinstance(data["index_patterns"], list), f"{filename} index_patterns must be a list"


def test_template_structure(mapping_data):
    """Each template must have settings and mappings."""
    filename, data = mapping_data
    tmpl = data["template"]
    assert "settings" in tmpl, f"{filename} missing template.settings"
    assert "mappings" in tmpl, f"{filename} missing template.mappings"


# ---------------------------------------------------------------------------
# Settings tests
# ---------------------------------------------------------------------------

def test_ilm_policy(mapping_data):
    """All templates must reference the correct ILM policy."""
    filename, data = mapping_data
    ilm_name = data["template"]["settings"].get("index.lifecycle.name")
    assert ilm_name == EXPECTED_ILM_POLICY, (
        f"{filename}: expected ILM policy '{EXPECTED_ILM_POLICY}', "
        f"got '{ilm_name}'"
    )


def test_ilm_rollover_alias(mapping_data):
    """All templates must have a rollover alias."""
    filename, data = mapping_data
    alias = data["template"]["settings"].get("index.lifecycle.rollover_alias")
    assert alias is not None, f"{filename} missing index.lifecycle.rollover_alias"
    assert alias.startswith("sec-"), f"{filename} rollover alias must start with 'sec-', got '{alias}'"


def test_shard_count(mapping_data):
    """Verify shard count matches expected values for high vs normal traffic indices."""
    filename, data = mapping_data
    shards = data["template"]["settings"].get("number_of_shards")

    if filename in HIGH_SHARD_TEMPLATES:
        assert shards == 5, (
            f"{filename} expected 5 shards (high traffic), got {shards}"
        )
    else:
        assert shards == 3, (
            f"{filename} expected 3 shards, got {shards}"
        )


def test_replica_count(mapping_data):
    """All templates must have at least 1 replica."""
    filename, data = mapping_data
    replicas = data["template"]["settings"].get("number_of_replicas")
    assert replicas == 1, f"{filename} expected 1 replica, got {replicas}"


def test_refresh_interval(mapping_data):
    """All templates must set refresh_interval."""
    filename, data = mapping_data
    interval = data["template"]["settings"].get("refresh_interval")
    assert interval is not None, f"{filename} missing refresh_interval"


# ---------------------------------------------------------------------------
# Mappings tests
# ---------------------------------------------------------------------------

def test_dynamic_strict(mapping_data):
    """All templates must use dynamic: strict."""
    filename, data = mapping_data
    dynamic = data["template"]["mappings"].get("dynamic")
    assert dynamic == "strict", (
        f"{filename}: expected dynamic: 'strict', got '{dynamic}'"
    )


def test_common_fields_present(mapping_data):
    """All templates must include all required common fields."""
    filename, data = mapping_data
    props = data["template"]["mappings"].get("properties", {})
    for field in REQUIRED_COMMON_FIELDS:
        assert field in props, (
            f"{filename} missing required common field: {field}"
        )


def test_common_field_types(mapping_data):
    """Verify common field types are correct."""
    filename, data = mapping_data
    props = data["template"]["mappings"].get("properties", {})
    for field, expected_type in COMMON_FIELD_TYPES.items():
        if field in props:
            actual_type = props[field]["type"]
            assert actual_type == expected_type, (
                f"{filename}: '{field}' expected type '{expected_type}', "
                f"got '{actual_type}'"
            )


def test_raw_log_not_indexed(mapping_data):
    """raw_log must have index: false."""
    filename, data = mapping_data
    raw_log = data["template"]["mappings"]["properties"].get("raw_log", {})
    assert raw_log.get("index") is False, (
        f"{filename}: raw_log must have index: false"
    )


# ---------------------------------------------------------------------------
# auth_log specific tests
# ---------------------------------------------------------------------------

def test_auth_log_no_ecs_dotted_fields():
    """auth_log.json must not contain ECS dotted fields after migration."""
    auth_path = os.path.join(MAPPINGS_DIR, "auth_log.json")
    if not os.path.exists(auth_path):
        pytest.skip("auth_log.json not found")

    with open(auth_path, "r") as f:
        data = json.load(f)
    props = data["template"]["mappings"].get("properties", {})

    for ecs_field in AUTH_ECS_DOTTED_FIELDS:
        assert ecs_field not in props, (
            f"auth_log.json still contains ECS dotted field: {ecs_field}. "
            "Migration to flat underscore is required."
        )


def test_auth_log_has_flat_fields():
    """auth_log.json must have flattened underscore fields after migration."""
    auth_path = os.path.join(MAPPINGS_DIR, "auth_log.json")
    if not os.path.exists(auth_path):
        pytest.skip("auth_log.json not found")

    with open(auth_path, "r") as f:
        data = json.load(f)
    props = data["template"]["mappings"].get("properties", {})

    required_flat_fields = [
        "event_type",
        "src_ip",
        "dst_ip",
        "hostname",
        "action",
        "user_name",
        "auth_method",
        "auth_result",
        "mfa_type",
    ]
    for field in required_flat_fields:
        assert field in props, (
            f"auth_log.json missing required flattened field: {field}"
        )


# ---------------------------------------------------------------------------
# Index pattern tests
# ---------------------------------------------------------------------------

def test_index_pattern_format(mapping_data):
    """index_patterns should follow the 'sec-{type}-*' pattern."""
    filename, data = mapping_data
    patterns = data["index_patterns"]
    for pat in patterns:
        assert pat.startswith("sec-"), (
            f"{filename}: index_pattern '{pat}' must start with 'sec-'"
        )
        assert pat.endswith("-*"), (
            f"{filename}: index_pattern '{pat}' must end with '-*'"
        )
        # Derive index type from filename (remove '_log.json')
        idx_type = filename.replace("_log.json", "")
        # vulnerability → index pattern sec-vulnerability-*
        assert pat == f"sec-{idx_type}-*", (
            f"{filename}: expected index_pattern 'sec-{idx_type}-*', got '{pat}'"
        )


# ---------------------------------------------------------------------------
# Cross-file consistency
# ---------------------------------------------------------------------------

def test_all_index_patterns_unique():
    """No two templates should share the same index_pattern."""
    pattern_map: dict = {}
    for fpath in _load_mappings():
        with open(fpath, "r") as f:
            data = json.load(f)
        basename = os.path.basename(fpath)
        patterns = data.get("index_patterns", [])
        for pat in patterns:
            assert pat not in pattern_map, (
                f"Duplicate index_pattern '{pat}' in {basename} "
                f"(also in {pattern_map[pat]})"
            )
            pattern_map[pat] = basename
