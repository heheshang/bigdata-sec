package com.bigdata.sec.common.es.delta;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.Time;
import co.elastic.clients.elasticsearch.core.*;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.JsonData;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * 增量挖掘执行器，基于 Elasticsearch PIT + search_after 实现高效分页扫描。
 *
 * <p>核心功能：
 * <ul>
 *   <li>增量挖掘（executeDeltaMine）：根据游标时间戳增量扫描 ES 索引</li>
 *   <li>实体挖掘（executeEntityMine）：对 HIGH 风险实体在 19 个索引中交叉检索</li>
 *   <li>去重：通过 _fingerprint 字段 + 已驳回实体过滤</li>
 *   <li>容错：Resilience4j CircuitBreaker（50% 失败率打开，30s 半开）</li>
 * </ul>
 * <p>注意：PIT 必须在使用完毕后手动关闭，否则 ES 会泄漏资源。
 */
@Component
public class DeltaMiningExecutor {

    private static final Logger log = LoggerFactory.getLogger(DeltaMiningExecutor.class);
    private static final Time PIT_KEEP_ALIVE = Time.of(t -> t.time("5m"));
    /** 连续空页重试上限，处理 ES 刷新延迟场景 */
    private static final int MAX_EMPTY_PAGE_RETRIES = 3;

    /** 19 个安全 ES 索引通配符，覆盖主机/网络/应用/审计/认证/DNS/代理/防火墙/进程/文件/注册表/云/容器/K8s/威胁/告警/漏洞/邮件/DLP */
    private static final List<String> ALL_INDICES = List.of(
        "sec-host-*", "sec-network-*", "sec-app-*", "sec-audit-*", "sec-auth-*",
        "sec-dns-*", "sec-proxy-*", "sec-firewall-*", "sec-process-*", "sec-file-*",
        "sec-registry-*", "sec-cloud-*", "sec-container-*", "sec-kubernetes-*",
        "sec-threat-*", "sec-alert-*", "sec-vulnerability-*", "sec-email-*", "sec-dlp-*"
    );

    public static class EntityFilter {
        private String type;
        private String value;
        private int eventCount;
        private List<String> indicesSeen;

        public EntityFilter() {}

        public EntityFilter(String type, String value, int eventCount, List<String> indicesSeen) {
            this.type = type;
            this.value = value;
            this.eventCount = eventCount;
            this.indicesSeen = indicesSeen;
        }

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
        public int getEventCount() { return eventCount; }
        public void setEventCount(int eventCount) { this.eventCount = eventCount; }
        public List<String> getIndicesSeen() { return indicesSeen; }
        public void setIndicesSeen(List<String> indicesSeen) { this.indicesSeen = indicesSeen; }
    }

    private final DeltaMiningRepository deltaMiningRepository;

    private List<EntityFilter> filterDismissedEntities(List<EntityFilter> entities) {
        try {
            Set<String> dismissed = new HashSet<>(deltaMiningRepository.findDistinctDismissedEntityValues());
            if (dismissed.isEmpty()) return entities;

            List<EntityFilter> active = entities.stream()
                .filter(e -> !dismissed.contains(e.getValue()))
                .collect(Collectors.toList());
            log.info("Filtered {} dismissed entities from drill-down ({} remain)",
                entities.size() - active.size(), active.size());
            return active;
        } catch (Exception e) {
            log.warn("Failed to load dismissed entities, proceeding unfiltered: {}", e.getMessage());
            return entities;
        }
    }

    public static List<String> getAllIndices() {
        return ALL_INDICES;
    }

    private final ExecutorService threadPool = new ThreadPoolExecutor(
        4, 8, 60L, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(100),
        new ThreadPoolExecutor.CallerRunsPolicy()
    );

    private final CircuitBreaker circuitBreaker = CircuitBreaker.of("es-mining",
        CircuitBreakerConfig.custom()
            .failureRateThreshold(50)
            .slidingWindowSize(20)
            .minimumNumberOfCalls(5)
            .permittedNumberOfCallsInHalfOpenState(3)
            .waitDurationInOpenState(Duration.ofSeconds(30))
            .build());

    private final DeltaMiningTracker tracker;
    private final ElasticsearchClient esClient;

    public DeltaMiningExecutor(DeltaMiningTracker tracker, ElasticsearchClient esClient,
                                DeltaMiningRepository deltaMiningRepository) {
        this.tracker = tracker;
        this.esClient = esClient;
        this.deltaMiningRepository = deltaMiningRepository;
    }

    /**
     * 实体挖掘：根据 EntityFilter 列表，对 19 个 ES 索引交叉检索 src_ip/hostname/user_name。
     *
     * <p>自动过滤已被分析驳回的实体（从 PostgreSQL analysis_feedback 读取）。
     * 支持时间窗口限制，窗口默认扩展前 7 天。
     */
    public List<Map<String, Object>> executeEntityMine(
            Long taskId, List<EntityFilter> entities, String timeStart, String timeEnd) {
        List<EntityFilter> filtered = filterDismissedEntities(entities);
        if (filtered.isEmpty()) return List.of();

        return circuitBreaker.executeSupplier(() -> {
            try {
                Set<String> fingerprints = new HashSet<>();
                List<Map<String, Object>> merged = new ArrayList<>();

                for (EntityFilter entity : filtered) {
                    for (String index : ALL_INDICES) {
                        scanEntityIndex(taskId, entity, index, timeStart, timeEnd, fingerprints, merged);
                    }
                }

                log.info("Entity mine for task {} returned {} deduplicated events across {} entities",
                    taskId, merged.size(), entities.size());
                return merged;
            } catch (Exception e) {
                throw new RuntimeException("Entity mining failed for task: " + taskId, e);
            }
        });
    }

    private void scanEntityIndex(Long taskId, EntityFilter entity, String index,
                                  String timeStart, String timeEnd,
                                  Set<String> fingerprints, List<Map<String, Object>> merged) {
        final String pitId;
        try {
            pitId = esClient.openPointInTime(
                OpenPointInTimeRequest.of(r -> r.index(index).keepAlive(PIT_KEEP_ALIVE))
            ).id();
        } catch (IOException e) {
            log.warn("Failed to open PIT for index {} entity {}: {}", index, entity.getValue(), e.getMessage());
            return;
        }

        try {
            List<FieldValue> searchAfter = null;
            int emptyPages = 0;

            while (true) {
                SearchRequest.Builder reqBuilder = new SearchRequest.Builder()
                    .pit(p -> p.id(pitId).keepAlive(PIT_KEEP_ALIVE))
                    .query(q -> q.bool(b -> {
                        b.should(s -> s.term(t -> t.field("src_ip").value(entity.getValue())));
                        b.should(s -> s.term(t -> t.field("hostname").value(entity.getValue())));
                        b.should(s -> s.term(t -> t.field("user_name").value(entity.getValue())));
                        b.minimumShouldMatch("1");
                        if (timeStart != null && timeEnd != null) {
                            b.must(m -> m.range(r -> r
                                .field("@timestamp")
                                .gte(JsonData.of(timeStart))
                                .lte(JsonData.of(timeEnd))
                            ));
                        }
                        return b;
                    }))
                    .sort(s -> s.field(f -> f.field("@timestamp").order(SortOrder.Asc)))
                    .size(5000);

                if (searchAfter != null) {
                    reqBuilder.searchAfter(searchAfter);
                }

                SearchResponse<Map> resp = esClient.search(reqBuilder.build(), Map.class);
                List<Hit<Map>> hits = resp.hits().hits();
                if (hits.isEmpty()) {
                    emptyPages++;
                    if (emptyPages >= MAX_EMPTY_PAGE_RETRIES) break;
                    continue;
                }
                emptyPages = 0;

                for (Hit<Map> hit : hits) {
                    Map<String, Object> source = hit.source();
                    if (source != null) {
                        String fp = (String) source.get("_fingerprint");
                        if (fp != null && fingerprints.add(fp)) {
                            source.put("_index", hit.index());
                            merged.add(source);
                        }
                    }
                }
                searchAfter = hits.get(hits.size() - 1).sort();
            }
        } catch (IOException e) {
            log.warn("Entity mine failed for index {} entity {}: {}",
                index, entity.getValue(), e.getMessage());
        } finally {
            try {
                esClient.closePointInTime(ClosePointInTimeRequest.of(r -> r.id(pitId)));
            } catch (IOException e) {
                log.warn("Failed to close PIT for index {}", index, e);
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        threadPool.shutdown();
        try {
            if (!threadPool.awaitTermination(5, TimeUnit.SECONDS)) {
                threadPool.shutdownNow();
            }
        } catch (InterruptedException e) {
            threadPool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 增量挖掘：根据游标（tracker）增量扫描单个 ES 索引，支持 PIT + search_after 分页。
     *
     * <p>用于正常任务执行流程的初始数据拉取，结果 → 证据打包 → AI 分析。
     */
    public List<Object> executeDeltaMine(String index, Long taskConfigId, Long taskExecutionId) {
        MDC.put("taskId", String.valueOf(taskConfigId));
        MDC.put("executionId", String.valueOf(taskExecutionId));
        long startTime = System.currentTimeMillis();
        log.info("ES delta mine start: index={} taskConfigId={}", index, taskConfigId);

        return circuitBreaker.executeSupplier(() -> {
            try {
                Instant since = tracker.getLastRun(index, taskConfigId);
                boolean isFullScan = (since == null);
                if (since == null) since = Instant.EPOCH;
                log.info("Delta mine cursor: {} (fullScan={})", since, isFullScan);

                String pitId = esClient.openPointInTime(
                    OpenPointInTimeRequest.of(r -> r.index(index).keepAlive(PIT_KEEP_ALIVE))
                ).id();

                try {
                    List<Object> allHits = new ArrayList<>();
                    List<FieldValue> searchAfter = null;
                    JsonData sinceJson = JsonData.of(since.toString());
                    int emptyPages = 0;
                    int totalPages = 0;

                    while (true) {
                        SearchRequest.Builder reqBuilder = new SearchRequest.Builder()
                            .pit(p -> p.id(pitId).keepAlive(PIT_KEEP_ALIVE))
                            .query(q -> q.range(r -> r.field("@timestamp").gte(sinceJson)))
                            .sort(s -> s.field(f -> f.field("@timestamp").order(SortOrder.Asc)))
                            .size(5000);

                        if (searchAfter != null) {
                            reqBuilder.searchAfter(searchAfter);
                        }

                        SearchResponse<Object> resp = esClient.search(reqBuilder.build(), Object.class);
                        List<Hit<Object>> hits = resp.hits().hits();
                        if (hits.isEmpty()) {
                            emptyPages++;
                            if (emptyPages >= MAX_EMPTY_PAGE_RETRIES) break;
                            continue;
                        }
                        emptyPages = 0;
                        totalPages++;

                        allHits.addAll(hits.stream().map(Hit::source).toList());
                        searchAfter = hits.get(hits.size() - 1).sort();
                    }

                    tracker.recordRun(taskExecutionId, Instant.now());
                    long elapsed = System.currentTimeMillis() - startTime;
                    log.info("ES delta mine done: index={} hits={} pages={} elapsed={}ms",
                        index, allHits.size(), totalPages, elapsed);
                    return allHits;
                } finally {
                    esClient.closePointInTime(
                        ClosePointInTimeRequest.of(r -> r.id(pitId))
                    );
                }
            } catch (IOException e) {
                log.error("ES delta mining failed for index: {}", index, e);
                throw new RuntimeException("ES delta mining failed for index: " + index, e);
            }
        });
    }

    /** 异步版增量挖掘，通过线程池提交，避免阻塞主线程 */
    public CompletableFuture<List<Object>> executeDeltaMineAsync(
            String index, Long taskConfigId, Long taskExecutionId) {
        return CompletableFuture.supplyAsync(
            () -> executeDeltaMine(index, taskConfigId, taskExecutionId),
            threadPool
        );
    }
}
