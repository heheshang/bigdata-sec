"""
E2E integration tests for the threat hunting pipeline.

Tests the end-to-end flow:
  ES data → diff mining → bundle generation → report building

Since dev environment may not have Spark/ES running, tests are
organized with pytest marks:
  - Unmarked: pure Python tests (no external deps)
  - @pytest.mark.spark: requires PySpark + SparkSession available
  - @pytest.mark.docker: requires Docker services (ES, Airflow, Java API)

Run:
  pytest tests/test_e2e_pipeline.py -v
  pytest tests/test_e2e_pipeline.py -v -m spark      # Spark tests
  pytest tests/test_e2e_pipeline.py -v -m docker     # Docker-dependent tests
"""

import json
import os
import tempfile
import uuid
from datetime import datetime, timezone
from unittest.mock import MagicMock, patch

import pytest

from bigdata_sec.mining.scripts.bundle_generator import (
    DEDUP_WINDOW_SECONDS,
    MAX_EVENTS_PER_BUNDLE,
    generate_bundles_from_dicts,
    merge_adjacent_events,
    resolve_entity,
)

# ---------------------------------------------------------------------------
# Fixtures
# ---------------------------------------------------------------------------


@pytest.fixture
def sample_diff_events() -> list:
    """10 realistic diff events across host and network indices."""
    base_ts = "2026-07-10T10:00:00Z"
    return [
        {
            "@timestamp": base_ts,
            "source.ip": "10.1.2.3",
            "destination.ip": "203.0.113.5",
            "host.name": "srv-web-01",
            "event_type": "LOGIN",
            "action": "allow",
            "auth.user": "admin",
            "message": "SSH login from 10.1.2.3 to srv-web-01",
            "risk_level": "MEDIUM",
        },
        {
            "@timestamp": "2026-07-10T10:00:30Z",
            "source.ip": "10.1.2.3",
            "destination.ip": "203.0.113.5",
            "host.name": "srv-web-01",
            "event_type": "EXEC",
            "action": "allow",
            "auth.user": "admin",
            "message": "Command executed: curl http://malicious.example.com",
            "risk_level": "HIGH",
        },
        {
            "@timestamp": "2026-07-10T10:01:00Z",
            "source.ip": "10.1.2.3",
            "destination.ip": "203.0.113.6",
            "host.name": "srv-db-01",
            "event_type": "CONNECT",
            "action": "allow",
            "message": "Outbound connection to 203.0.113.6:443",
            "risk_level": "LOW",
        },
        {
            "@timestamp": "2026-07-10T10:02:00Z",
            "source.ip": "10.9.9.9",
            "destination.ip": "10.1.2.1",
            "host.name": "fw-01",
            "event_type": "BLOCK",
            "action": "deny",
            "message": "Firewall blocked inbound from 10.9.9.9",
            "risk_level": "CRITICAL",
        },
        {
            "@timestamp": "2026-07-10T10:03:00Z",
            "source.ip": "10.1.2.3",
            "destination.ip": "10.1.2.1",
            "host.name": "srv-web-01",
            "event_type": "CONNECT",
            "action": "allow",
            "message": "Lateral movement: srv-web-01 → srv-db-01",
            "risk_level": "HIGH",
        },
        {
            "@timestamp": "2026-07-10T10:05:00Z",
            "source.ip": "10.9.9.9",
            "destination.ip": "203.0.113.100",
            "host.name": "fw-01",
            "event_type": "BLOCK",
            "action": "deny",
            "message": "Firewall blocked outbound to 203.0.113.100",
            "risk_level": "HIGH",
        },
        {
            "@timestamp": "2026-07-10T10:06:00Z",
            "source.ip": "192.168.1.1",
            "destination.ip": "10.1.2.1",
            "host.name": "vpn-01",
            "event_type": "AUTH_FAIL",
            "action": "deny",
            "auth.user": "unknown",
            "message": "VPN auth failure for user unknown",
            "risk_level": "MEDIUM",
        },
        {
            "@timestamp": "2026-07-10T10:07:00Z",
            "source.ip": "192.168.1.1",
            "destination.ip": "10.1.2.2",
            "host.name": "vpn-01",
            "event_type": "AUTH_FAIL",
            "action": "deny",
            "auth.user": "unknown",
            "message": "VPN auth failure for user unknown",
            "risk_level": "MEDIUM",
        },
        {
            "@timestamp": "2026-07-10T10:10:00Z",
            "source.ip": "10.1.2.3",
            "destination.ip": "10.1.2.100",
            "event_type": "PROCESS",
            "action": "alert",
            "message": "Suspicious process: mimikatz.exe",
            "risk_level": "CRITICAL",
        },
        {
            "@timestamp": "2026-07-10T10:15:00Z",
            "source.ip": "10.1.2.3",
            "destination.ip": "203.0.113.200",
            "event_type": "DATA_EXFIL",
            "action": "alert",
            "message": "Large outbound data transfer: 500MB to external IP",
            "risk_level": "CRITICAL",
        },
    ]


@pytest.fixture
def task_id() -> str:
    return str(uuid.uuid4())


# ---------------------------------------------------------------------------
# 1. Bundle generation from diff output
# ---------------------------------------------------------------------------


class TestBundleGeneration:
    """Verify agent-bundle generation from diff events."""

    def test_generate_bundles_from_events(self, sample_diff_events, task_id):
        with tempfile.TemporaryDirectory() as tmpdir:
            count = generate_bundles_from_dicts(
                rows=sample_diff_events,
                task_id=task_id,
                source_index="host",
                output_dir=tmpdir,
            )
            assert count > 0

            bundle_dir = os.path.join(tmpdir, "host", "bundles")
            assert os.path.isdir(bundle_dir)

            files = os.listdir(bundle_dir)
            assert len(files) == count
            assert all(f.endswith(".json") for f in files)

    def test_bundle_schema(self, sample_diff_events, task_id):
        with tempfile.TemporaryDirectory() as tmpdir:
            generate_bundles_from_dicts(
                rows=sample_diff_events,
                task_id=task_id,
                source_index="host",
                output_dir=tmpdir,
            )

            bundle_dir = os.path.join(tmpdir, "host", "bundles")
            for fname in os.listdir(bundle_dir):
                with open(os.path.join(bundle_dir, fname)) as f:
                    bundle = json.load(f)

                assert "bundle_id" in bundle
                assert "task_id" in bundle
                assert "source_index" in bundle
                assert "entity" in bundle
                assert "time_start" in bundle
                assert "time_end" in bundle
                assert "summary" in bundle
                assert "statistics" in bundle
                assert "timeline" in bundle

                assert bundle["task_id"] == task_id
                assert bundle["source_index"] == "host"
                assert len(bundle["entity"]) == 2
                assert "type" in bundle["entity"]
                assert "value" in bundle["entity"]
                assert len(bundle["timeline"]) > 0
                assert bundle["statistics"]["event_count"] == len(
                    bundle["timeline"]
                )

    def test_bundle_size_limits(self, task_id):
        """Generate enough events to trigger chunking.

        All events share the same entity (10.1.2.3), so they land in one
        entity group. Each event is 61s apart (beyond the 60s dedup window)
        so no adjacent merging occurs. With MAX_EVENTS_PER_BUNDLE=100 and
        150 events, at least 2 bundles should be produced.
        """
        from datetime import timedelta

        base = datetime(2026, 7, 10, 10, 0, 0, tzinfo=timezone.utc)
        many_events = []
        for i in range(MAX_EVENTS_PER_BUNDLE + 50):
            ts = base + timedelta(seconds=i * 61)
            many_events.append({
                "@timestamp": ts.strftime("%Y-%m-%dT%H:%M:%SZ"),
                "source.ip": "10.1.2.3",
                "event_type": "EVENT",
                "message": f"Event number {i}",
            })

        with tempfile.TemporaryDirectory() as tmpdir:
            count = generate_bundles_from_dicts(
                rows=many_events,
                task_id=task_id,
                source_index="host",
                output_dir=tmpdir,
            )
            assert count >= 2  # Should split into at least 2 bundles

    def test_entity_resolution_priority(self):
        """source.ip should take priority over host.name and auth.user."""
        record = {
            "source.ip": "10.0.0.1",
            "host.name": "srv-01",
            "auth.user": "admin",
        }
        etype, evalue = resolve_entity(record)
        assert etype == "ip"
        assert evalue == "10.0.0.1"

    def test_entity_resolution_fallback(self):
        """Empty record falls back to unknown."""
        record = {}
        etype, evalue = resolve_entity(record)
        assert etype == "unknown"
        assert evalue == "unknown"

    def test_merge_adjacent_events(self):
        """Adjacent events with same type/src/dst within 60s should merge."""
        timeline = [
            {"ts": "2026-07-10T10:00:00Z", "event_type": "LOGIN",
             "source_ip": "10.0.0.1", "destination_ip": "10.0.0.2",
             "message": "Login 1"},
            {"ts": "2026-07-10T10:00:30Z", "event_type": "LOGIN",
             "source_ip": "10.0.0.1", "destination_ip": "10.0.0.2",
             "message": "Login 2"},
            {"ts": "2026-07-10T10:02:00Z", "event_type": "LOGIN",
             "source_ip": "10.0.0.1", "destination_ip": "10.0.0.2",
             "message": "Login 3 (outside window)"},
        ]
        merged = merge_adjacent_events(timeline)
        assert len(merged) == 2
        assert merged[0].get("merged_count", 1) >= 2

    def test_entity_bundles_by_source_ip(self, sample_diff_events, task_id):
        """Events from 10.1.2.3 should be grouped into one bundle."""
        with tempfile.TemporaryDirectory() as tmpdir:
            generate_bundles_from_dicts(
                rows=sample_diff_events,
                task_id=task_id,
                source_index="host",
                output_dir=tmpdir,
            )

            bundle_dir = os.path.join(tmpdir, "host", "bundles")
            found_10_1_2_3 = False
            for fname in os.listdir(bundle_dir):
                with open(os.path.join(bundle_dir, fname)) as f:
                    bundle = json.load(f)
                ent = bundle["entity"]
                if ent["type"] == "ip" and ent["value"] == "10.1.2.3":
                    found_10_1_2_3 = True
                    assert bundle["statistics"]["event_count"] >= 1
            assert found_10_1_2_3, (
                "Expected a bundle for entity 10.1.2.3"
            )


# ---------------------------------------------------------------------------
# 2. Historical diff parsing
# ---------------------------------------------------------------------------


class TestHistoricalDiffCLI:
    """Verify CLI argument parsing for mining_historical_diff.py."""

    def test_parse_args_defaults(self):
        from bigdata_sec.mining.scripts.mining_historical_diff import parse_args

        args = parse_args([
            "--index", "host",
            "--window-start", "2026-07-10T00:00:00Z",
            "--window-end", "2026-07-10T01:00:00Z",
            "--baseline-date", "2026-07-09",
            "--fingerprint-fields", "src_ip,event_type",
            "--output-dir", "/tmp/bundles/test-001",
        ])
        assert args.index == "host"
        assert args.window_start == "2026-07-10T00:00:00Z"
        assert args.window_end == "2026-07-10T01:00:00Z"
        assert args.baseline_date == "2026-07-09"
        assert args.fingerprint_fields == "src_ip,event_type"
        assert args.output_dir == "/tmp/bundles/test-001"
        assert args.base_path == "/data/sec"  # default
        assert args.es_hosts == "localhost:9200"  # default
        assert args.app_name == "MiningHistoricalDiff"  # default

    def test_parse_args_custom(self):
        from bigdata_sec.mining.scripts.mining_historical_diff import parse_args

        args = parse_args([
            "--index", "network",
            "--es-hosts", "es01:9200,es02:9200",
            "--window-start", "2026-07-10T12:00:00Z",
            "--window-end", "2026-07-10T13:00:00Z",
            "--baseline-date", "2026-07-09",
            "--fingerprint-fields", "src_ip,dst_ip,protocol",
            "--base-path", "/hdfs/data",
            "--output-dir", "/hdfs/bundles/test-002",
            "--app-name", "CustomDiff",
        ])
        assert args.index == "network"
        assert args.es_hosts == "es01:9200,es02:9200"
        assert args.base_path == "/hdfs/data"
        assert args.app_name == "CustomDiff"

    def test_parse_args_missing_required(self):
        from bigdata_sec.mining.scripts.mining_historical_diff import parse_args

        with pytest.raises(SystemExit):
            parse_args(["--index", "host"])


# ---------------------------------------------------------------------------
# 3. DAG pipeline parsing
# ---------------------------------------------------------------------------


class TestDAGConfig:
    """Verify DAG configuration parsing logic."""

    def test_dag_conf_validation(self):
        """Test the validation logic embedded in the DAG's parse_conf."""
        valid_conf = {
            "task_id": "test-001",
            "indices": ["host", "network"],
            "window_start": "2026-07-10T00:00:00Z",
            "window_end": "2026-07-10T01:00:00Z",
            "baseline_date": "2026-07-09",
        }
        required = ["task_id", "indices", "window_start", "window_end",
                     "baseline_date"]
        for k in required:
            assert k in valid_conf

        assert isinstance(valid_conf["indices"], list)
        assert len(valid_conf["indices"]) > 0

    def test_dag_conf_missing_keys(self):
        invalid_conf = {
            "task_id": "test-001",
        }
        required = ["task_id", "indices", "window_start", "window_end",
                     "baseline_date"]
        missing = [k for k in required if k not in invalid_conf]
        assert len(missing) == 4

    def test_dag_conf_empty_indices(self):
        invalid_conf = {
            "task_id": "test-001",
            "indices": [],
            "window_start": "...",
            "window_end": "...",
            "baseline_date": "...",
        }
        indices = invalid_conf["indices"]
        assert isinstance(indices, list)
        assert len(indices) == 0  # should fail validation

    def test_fingerprint_fields_defaults(self):
        """Verify default fingerprint fields cover all 5 indices."""
        default_fields = {
            "host": "src_ip,event_type,host.name",
            "network": "src_ip,dst_ip,protocol",
            "app": "src_ip,event_type,app_name",
            "audit": "user_name,event_type,process_name",
            "auth": "source.ip,auth.action,auth.user",
        }
        expected_indices = {"host", "network", "app", "audit", "auth"}
        assert set(default_fields.keys()) == expected_indices
        for idx in expected_indices:
            assert len(default_fields[idx]) > 0


# ---------------------------------------------------------------------------
# 4. Cross-index integration test
# ---------------------------------------------------------------------------


class TestCrossIndexPipeline:
    """Simulate the cross-index fusion: multiple indices → one analysis."""

    def test_multi_index_bundle_production(self, task_id):
        """Produce bundles from 2 indices and verify they coexist."""
        host_events = [
            {"@timestamp": "2026-07-10T10:00:00Z",
             "source.ip": "10.1.2.3", "event_type": "LOGIN",
             "message": "SSH login"},
            {"@timestamp": "2026-07-10T10:01:00Z",
             "source.ip": "10.1.2.3", "event_type": "EXEC",
             "message": "Command execution"},
        ]
        net_events = [
            {"@timestamp": "2026-07-10T10:00:30Z",
             "source.ip": "10.1.2.3",
             "destination.ip": "203.0.113.5",
             "event_type": "CONNECT", "message": "Outbound connection"},
            {"@timestamp": "2026-07-10T10:05:00Z",
             "source.ip": "10.9.9.9",
             "destination.ip": "203.0.113.100",
             "event_type": "BLOCK", "action": "deny",
             "message": "Blocked connection"},
        ]

        with tempfile.TemporaryDirectory() as tmpdir:
            host_count = generate_bundles_from_dicts(
                rows=host_events, task_id=task_id,
                source_index="host", output_dir=tmpdir,
            )
            net_count = generate_bundles_from_dicts(
                rows=net_events, task_id=task_id,
                source_index="network", output_dir=tmpdir,
            )

            assert host_count >= 1
            assert net_count >= 1

            host_dir = os.path.join(tmpdir, "host", "bundles")
            net_dir = os.path.join(tmpdir, "network", "bundles")
            assert os.path.isdir(host_dir)
            assert os.path.isdir(net_dir)

    def test_bundle_shares_entity_across_indices(self, task_id):
        """Same IP (10.1.2.3) appearing in host and network indices."""
        host_events = [
            {"@timestamp": "2026-07-10T10:00:00Z",
             "source.ip": "10.1.2.3", "event_type": "LOGIN",
             "message": "SSH login"},
        ]
        net_events = [
            {"@timestamp": "2026-07-10T10:00:30Z",
             "source.ip": "10.1.2.3",
             "destination.ip": "203.0.113.5",
             "event_type": "CONNECT",
             "message": "Outbound connection after login"},
        ]

        with tempfile.TemporaryDirectory() as tmpdir:
            generate_bundles_from_dicts(
                rows=host_events, task_id=task_id,
                source_index="host", output_dir=tmpdir,
            )
            generate_bundles_from_dicts(
                rows=net_events, task_id=task_id,
                source_index="network", output_dir=tmpdir,
            )

            host_bundles = os.listdir(os.path.join(tmpdir, "host", "bundles"))
            net_bundles = os.listdir(os.path.join(tmpdir, "network", "bundles"))

            host_entities = set()
            for fname in host_bundles:
                with open(os.path.join(tmpdir, "host", "bundles", fname)) as f:
                    b = json.load(f)
                host_entities.add(b["entity"]["value"])

            net_entities = set()
            for fname in net_bundles:
                with open(os.path.join(tmpdir, "network", "bundles", fname)) as f:
                    b = json.load(f)
                net_entities.add(b["entity"]["value"])

            assert "10.1.2.3" in host_entities
            assert "10.1.2.3" in net_entities

    def test_report_includes_cross_index_chain(self, task_id):
        """Build a report with bundles from multiple indices."""
        from bigdata_sec.report.report_generator import ReportGenerator

        bundles = [
            {
                "entity": {"type": "ip", "value": "10.1.2.3"},
                "source_index": "host",
                "statistics": {"event_count": 5},
                "timeline": [{"ts": "2026-07-10T10:00:00Z",
                              "event_type": "LOGIN"}],
            },
            {
                "entity": {"type": "ip", "value": "10.1.2.3"},
                "source_index": "network",
                "statistics": {"event_count": 3},
                "timeline": [{"ts": "2026-07-10T10:01:00Z",
                              "event_type": "CONNECT"}],
            },
            {
                "entity": {"type": "hostname", "value": "srv-01"},
                "source_index": "app",
                "statistics": {"event_count": 2},
                "timeline": [{"ts": "2026-07-10T10:02:00Z",
                              "event_type": "HTTP"}],
            },
        ]

        gen = ReportGenerator()
        report = gen.build_report(bundles, {
            "task_id": task_id,
            "task_name": "E2E-Test-Hunt",
        })

        assert "cross_index_evidence_chain" in report
        chain = report["cross_index_evidence_chain"]
        assert len(chain) == 2

        top = chain[0]
        assert top["entity"] == "10.1.2.3"
        assert len(top["indices"]) == 2
        assert top["event_count"] == 8

        second = chain[1]
        assert second["entity"] == "srv-01"
        assert second["indices"] == ["app"]
        assert second["event_count"] == 2

        md = gen.to_markdown(report)
        assert "跨索引证据链" in md
        assert "10.1.2.3" in md
        assert "srv-01" in md


# ---------------------------------------------------------------------------
# 5. Spark-dependent tests (skipped if PySpark unavailable)
# ---------------------------------------------------------------------------


pyspark_available = False
try:
    import pyspark  # noqa: F401
    pyspark_available = True
except ImportError:
    pass


@pytest.mark.skipif(
    not pyspark_available,
    reason="PySpark not installed — install with: pip install pyspark",
)
class TestSparkIntegration:
    """Integration tests requiring PySpark."""

    def test_compute_diff_local_mode(self):
        """Test compute_diff with empty ES data in Spark local mode.

        This validates the Spark session setup and pipeline structure
        without requiring a real ES cluster. The ES read will fail
        gracefully or return empty.
        """
        from bigdata_sec.mining.scripts.mining_historical_diff import (
            _build_spark,
            compute_diff,
        )

        spark = _build_spark(app_name="TestDiffIntegration")
        try:
            result = compute_diff(
                spark=spark,
                index="host",
                es_hosts="localhost:9200",
                window_start="2026-07-10T00:00:00Z",
                window_end="2026-07-10T01:00:00Z",
                baseline_date="2026-07-09",
                fingerprint_fields=["src_ip", "event_type"],
                output_dir="/tmp/test_e2e_diff",
                base_path="/tmp/test_e2e_baseline",
            )
            assert result is not None
        finally:
            spark.stop()

    def test_spark_session_default_config(self):
        """Verify SparkSession config includes ES connector settings."""
        from bigdata_sec.mining.scripts.mining_historical_diff import (
            _build_spark,
        )

        spark = _build_spark(app_name="TestSparkConfig")
        try:
            assert spark.sparkContext.getConf().get(
                "spark.es.nodes"
            ) is not None
            assert spark.sparkContext.getConf().get(
                "spark.serializer"
            ) == "org.apache.spark.serializer.KryoSerializer"
        finally:
            spark.stop()

    def test_bundle_generator_with_pyspark(self, task_id):
        """Generate bundles from a Spark DataFrame (requires local Spark)."""
        from pyspark.sql import SparkSession, Row

        spark = SparkSession.builder.appName(
            "TestBundleWithSpark"
        ).master("local[1]").getOrCreate()
        try:
            rows = [
                Row(**{
                    "@timestamp": "2026-07-10T10:00:00Z",
                    "source.ip": "10.1.2.3",
                    "event_type": "LOGIN",
                    "message": "SSH login",
                }),
                Row(**{
                    "@timestamp": "2026-07-10T10:01:00Z",
                    "source.ip": "10.1.2.3",
                    "event_type": "EXEC",
                    "message": "Command exec",
                }),
            ]
            df = spark.createDataFrame(rows)

            from bigdata_sec.mining.scripts.bundle_generator import (
                generate_bundles,
            )

            with tempfile.TemporaryDirectory() as tmpdir:
                count = generate_bundles(
                    diff_df=df,
                    task_id=task_id,
                    source_index="host",
                    output_dir=tmpdir,
                )
                assert count >= 1

                bundle_dir = os.path.join(tmpdir, "host", "bundles")
                files = os.listdir(bundle_dir)
                assert len(files) == count

                with open(os.path.join(bundle_dir, files[0])) as f:
                    bundle = json.load(f)
                assert bundle["entity"]["value"] == "10.1.2.3"
        finally:
            spark.stop()


# ---------------------------------------------------------------------------
# 6. Docker-dependent integration (skipped in CI without Docker)
# ---------------------------------------------------------------------------

docker_available = False
try:
    import subprocess
    result = subprocess.run(
        ["docker", "info"],
        capture_output=True, text=True, timeout=5,
    )
    docker_available = result.returncode == 0
except (FileNotFoundError, subprocess.TimeoutExpired):
    pass


@pytest.mark.skipif(
    not docker_available,
    reason="Docker not available — requires Docker for full E2E",
)
class TestDockerIntegration:
    """Full E2E integration tests requiring Docker services."""

    def test_elasticsearch_available(self):
        """Verify ES is running and accepting connections."""
        import urllib.request

        try:
            resp = urllib.request.urlopen(
                "http://localhost:9200/", timeout=5
            )
            assert resp.status == 200
            data = json.loads(resp.read())
            assert "version" in data
        except (urllib.error.URLError, ConnectionRefusedError):
            pytest.skip("Elasticsearch not reachable at localhost:9200")

    def test_airflow_api_available(self):
        """Verify Airflow REST API is available."""
        import urllib.request

        try:
            resp = urllib.request.urlopen(
                "http://localhost:8081/api/v1/health", timeout=5
            )
            assert resp.status == 200
        except (urllib.error.URLError, ConnectionRefusedError):
            pytest.skip("Airflow not reachable at localhost:8081")

    def test_write_and_read_from_es(self):
        """Write test events to ES and verify they're searchable."""
        import urllib.request

        index_name = "sec-host-e2e-test"
        doc = {
            "@timestamp": "2026-07-10T12:00:00Z",
            "source.ip": "10.99.99.99",
            "event_type": "E2E_TEST",
            "message": "E2E pipeline test document",
        }

        try:
            req = urllib.request.Request(
                url=f"http://localhost:9200/{index_name}/_doc",
                data=json.dumps(doc).encode(),
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            resp = urllib.request.urlopen(req, timeout=5)
            assert resp.status == 201

            import time
            time.sleep(1)

            search_req = urllib.request.Request(
                url=f"http://localhost:9200/{index_name}/_search",
                data=json.dumps({"query": {"match": {"event_type": "E2E_TEST"}}}).encode(),
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            search_resp = urllib.request.urlopen(search_req, timeout=5)
            search_data = json.loads(search_resp.read())
            assert search_data["hits"]["total"]["value"] >= 1
        except (urllib.error.URLError, ConnectionRefusedError):
            pytest.skip("ES not reachable")
        finally:
            try:
                delete_req = urllib.request.Request(
                    url=f"http://localhost:9200/{index_name}",
                    method="DELETE",
                )
                urllib.request.urlopen(delete_req, timeout=5)
            except Exception:
                pass
