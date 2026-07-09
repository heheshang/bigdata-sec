package com.bigdata.sec.common.evidence;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class EvidenceBundleCompressorTest {

    private final EvidenceFieldFilter fieldFilter = new EvidenceFieldFilter();
    private final EvidenceBundleCompressor compressor = new EvidenceBundleCompressor(fieldFilter);

    @Test
    void testFieldFilter() {
        Map<String, Object> source = new HashMap<>();
        source.put("@timestamp", "2024-01-01T00:00:00Z");
        source.put("device_id", "host-001");
        source.put("irrelevant_field", "should be removed");

        Map<String, Object> filtered = fieldFilter.filter(source);
        assertEquals(2, filtered.size());
        assertFalse(filtered.containsKey("irrelevant_field"));
    }

    @Test
    void testDedup() {
        Map<String, Object> evt1 = Map.of("raw_log", "log content", "@timestamp", "t1");
        Map<String, Object> evt2 = Map.of("raw_log", "log content", "@timestamp", "t2");

        assertFalse(fieldFilter.isDuplicate(evt1));
        assertTrue(fieldFilter.isDuplicate(evt2)); // same raw_log content
    }

    @Test
    void testCompression() throws Exception {
        List<Map<String, Object>> records = List.of(
            Map.of("@timestamp", "t1", "event_type", "LOGIN", "raw_log", "user logged in"),
            Map.of("@timestamp", "t2", "event_type", "ALERT", "raw_log", "user logged in") // duplicate raw_log
        );
        Path tmpDir = Files.createTempDirectory("evidence-test");
        String path = compressor.compressToJsonLines(records, tmpDir, "task-1", "host");
        assertTrue(Files.exists(Path.of(path)));
        assertTrue(Files.size(Path.of(path)) > 0);
        Files.deleteIfExists(Path.of(path));
    }

    @Test
    void testCompressionRatio() {
        List<Map<String, Object>> records = List.of(
            Map.of("@timestamp", "t1", "event_type", "LOGIN", "risk_level", "HIGH",
                   "src_ip", "10.0.0.1", "dst_ip", "10.0.0.2", "raw_log", "a".repeat(1000))
        );
        long ratio = compressor.estimateCompressionRatio(records);
        assertTrue(ratio >= 1);
    }
}