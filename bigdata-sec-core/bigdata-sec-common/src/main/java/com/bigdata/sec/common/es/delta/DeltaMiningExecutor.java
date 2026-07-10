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
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

@Component
public class DeltaMiningExecutor {

    private static final Time PIT_KEEP_ALIVE = Time.of(t -> t.time("5m"));
    private static final int MAX_EMPTY_PAGE_RETRIES = 3;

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

    public DeltaMiningExecutor(DeltaMiningTracker tracker, ElasticsearchClient esClient) {
        this.tracker = tracker;
        this.esClient = esClient;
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

    public List<Object> executeDeltaMine(String index, Long taskConfigId, Long taskExecutionId) {
        return circuitBreaker.executeSupplier(() -> {
            try {
                Instant since = tracker.getLastRun(index, taskConfigId);
                if (since == null) since = Instant.EPOCH;

                String pitId = esClient.openPointInTime(
                    OpenPointInTimeRequest.of(r -> r.index(index).keepAlive(PIT_KEEP_ALIVE))
                ).id();

                try {
                    List<Object> allHits = new ArrayList<>();
                    List<FieldValue> searchAfter = null;
                    JsonData sinceJson = JsonData.of(since.toString());
                    int emptyPages = 0;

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

                        allHits.addAll(hits.stream().map(Hit::source).toList());
                        searchAfter = hits.get(hits.size() - 1).sort();
                    }

                    tracker.recordRun(taskExecutionId, Instant.now());
                    return allHits;
                } finally {
                    esClient.closePointInTime(
                        ClosePointInTimeRequest.of(r -> r.id(pitId))
                    );
                }
            } catch (IOException e) {
                throw new RuntimeException("ES delta mining failed for index: " + index, e);
            }
        });
    }

    public CompletableFuture<List<Object>> executeDeltaMineAsync(
            String index, Long taskConfigId, Long taskExecutionId) {
        return CompletableFuture.supplyAsync(
            () -> executeDeltaMine(index, taskConfigId, taskExecutionId),
            threadPool
        );
    }
}
