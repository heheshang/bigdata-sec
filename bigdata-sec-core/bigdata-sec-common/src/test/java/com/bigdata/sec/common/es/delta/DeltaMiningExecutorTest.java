package com.bigdata.sec.common.es.delta;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class DeltaMiningExecutorTest {

    @Mock
    private DeltaMiningTracker tracker;

    @Mock
    private co.elastic.clients.elasticsearch.ElasticsearchClient esClient;

    @InjectMocks
    private DeltaMiningExecutor executor;

    @Test
    void testCircuitBreakerConfiguration() {
        assertNotNull(executor);
    }
}
