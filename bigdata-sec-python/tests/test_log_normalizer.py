import json
import pytest
from bigdata_sec.preprocessing.log_normalizer import normalize_log


class TestLogNormalizer:
    def test_json_normalization(self):
        raw = '{"timestamp": "2024-01-15T10:30:00Z", "host": "server01", "level": "ERROR", "message": "Disk full", "disk_usage": 99}'
        result = normalize_log(raw, "json")
        assert result["source_type"] == "json"
        assert result["host"] == "server01"
        assert result["severity"] == 4
        assert result["normalized_fields"]["message"] == "Disk full"
        assert result["normalized_fields"]["disk_usage"] == 99

    def test_invalid_json(self):
        result = normalize_log("{broken", "json")
        assert "_parse_error" in result["normalized_fields"]

    def test_json_auto_detect(self):
        result = normalize_log('{"test": "value"}')
        assert result["source_type"] == "json"

    def test_syslog_normalization(self):
        raw = "Mar 15 10:30:45 webserver sshd[12345]: Failed password for root from 10.0.0.1 port 22 ssh2"
        result = normalize_log(raw, "syslog")
        assert result["host"] == "webserver"
        assert result["normalized_fields"]["application"] == "sshd"

    def test_nginx_normalization(self):
        raw = '192.168.1.1 - admin [10/Jan/2024:13:55:36 +0000] "GET /admin HTTP/1.1" 403 1234 "-" "Mozilla/5.0"'
        result = normalize_log(raw, "nginx")
        assert result["host"] == "192.168.1.1"
        assert result["normalized_fields"]["status"] == 403
        assert result["severity"] == 3

    def test_nginx_500_severity(self):
        raw = '10.0.0.1 - - [10/Jan/2024:13:55:36 +0000] "GET /error HTTP/1.1" 500 4321 "-" "curl/7.68"'
        result = normalize_log(raw, "nginx")
        assert result["severity"] == 4

    def test_unknown_format(self):
        result = normalize_log("some random log line", "unknown")
        assert result["severity"] == 2
        assert result["raw_message"] == "some random log line"
