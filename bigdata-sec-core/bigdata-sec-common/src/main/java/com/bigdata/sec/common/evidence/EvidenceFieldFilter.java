package com.bigdata.sec.common.evidence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * 证据字段过滤器：提取核心安全字段、内容级去重。
 *
 * <p>核心字段白名单：@timestamp, src_ip, dst_ip, user_name, process_name 等 12 个。
 * 去重依据：raw_log / message 字段的 SHA-256 哈希，LRU 缓存上限 10 万条。
 */
@Component
public class EvidenceFieldFilter {

    private static final Logger log = LoggerFactory.getLogger(EvidenceFieldFilter.class);

    private static final Set<String> CORE_FIELDS = Set.of(
        "@timestamp", "device_id", "event_type", "risk_level",
        "src_ip", "dst_ip", "src_port", "dst_port", "protocol",
        "user_name", "process_name", "process_id", "file_path", "file_hash"
    );

    private static final Set<String> DEDUP_FIELDS = Set.of("raw_log", "message");

    private static final int MAX_DEDUP_SIZE = 100_000;

    private final LinkedHashMap<String, Boolean> contentDedup = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > MAX_DEDUP_SIZE;
        }
    };

    /** 提取白名单字段，用于减少 AI 分析的上下文噪音 */
    public Map<String, Object> filter(Map<String, Object> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String field : CORE_FIELDS) {
            if (source.containsKey(field)) {
                result.put(field, source.get(field));
            }
        }
        return result;
    }

    /** 判断是否重复（基于 raw_log / message 的 SHA-256 哈希 + LRU 缓存） */
    public boolean isDuplicate(Map<String, Object> source) {
        for (String field : DEDUP_FIELDS) {
            if (source.containsKey(field)) {
                Object val = source.get(field);
                String hash = sha256(String.valueOf(val) + field);
                if (contentDedup.containsKey(hash)) {
                    log.debug("Dedup hit: field={} hash={}", field, hash);
                    return true;
                }
                contentDedup.put(hash, Boolean.TRUE);
            }
        }
        return false;
    }

    /** 重置去重缓存（每个任务执行前调用，防止跨任务误判） */
    public void resetDedup() {
        log.info("Resetting dedup cache: size={}", contentDedup.size());
        contentDedup.clear();
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }
}