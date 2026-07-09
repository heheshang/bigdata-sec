package com.bigdata.sec.common.evidence;

import java.util.*;

public class EvidenceFieldFilter {

    private static final Set<String> CORE_FIELDS = Set.of(
        "@timestamp", "device_id", "event_type", "risk_level",
        "src_ip", "dst_ip", "src_port", "dst_port", "protocol",
        "user_name", "process_name", "process_id", "file_path", "file_hash"
    );

    private static final Set<String> DEDUP_FIELDS = Set.of("raw_log", "message");

    private final Set<String> contentDedup = new HashSet<>();

    public Map<String, Object> filter(Map<String, Object> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String field : CORE_FIELDS) {
            if (source.containsKey(field)) {
                result.put(field, source.get(field));
            }
        }
        return result;
    }

    public boolean isDuplicate(Map<String, Object> source) {
        for (String field : DEDUP_FIELDS) {
            if (source.containsKey(field)) {
                String hash = Objects.hash(source.get(field)) + field;
                if (!contentDedup.add(hash)) return true;
            }
        }
        return false;
    }

    public void resetDedup() {
        contentDedup.clear();
    }
}