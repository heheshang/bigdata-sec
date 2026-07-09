package com.bigdata.sec.common.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.indices.ElasticsearchIndicesClient;
import co.elastic.clients.transport.endpoints.BooleanResponse;
import org.elasticsearch.client.Request;
import org.elasticsearch.client.Response;
import org.elasticsearch.client.RestClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.function.Function;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class EsIndexManagerTest {

    private ElasticsearchIndicesClient mockIndices;
    private RestClient mockLowClient;
    private Response mockResponse;
    private EsIndexManager manager;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mockIndices = mock(ElasticsearchIndicesClient.class);
        mockLowClient = mock(RestClient.class);
        mockResponse = mock(Response.class);
        ElasticsearchClient mockClient = mock(ElasticsearchClient.class);
        lenient().when(mockClient.indices()).thenReturn(mockIndices);
        manager = new EsIndexManager(mockClient, mockLowClient);
    }

    @Test
    void bootstrapIndex_whenNotExists_createsIndex() throws Exception {
        BooleanResponse existsResult = mock(BooleanResponse.class);
        when(existsResult.value()).thenReturn(false);
        when(mockIndices.exists(any(Function.class))).thenReturn(existsResult);

        manager.bootstrapIndex("sec-host");

        verify(mockIndices).exists(any(Function.class));
        verify(mockIndices).create(any(Function.class));
    }

    @Test
    void bootstrapIndex_whenExists_skipsCreate() throws Exception {
        BooleanResponse existsResult = mock(BooleanResponse.class);
        when(existsResult.value()).thenReturn(true);
        when(mockIndices.exists(any(Function.class))).thenReturn(existsResult);

        manager.bootstrapIndex("sec-host");

        verify(mockIndices).exists(any(Function.class));
        verify(mockIndices, never()).create(any(Function.class));
    }

    @Test
    void applyIlmPolicy_sendsPutRequest() throws Exception {
        String policyJson = "{\"policy\":{\"phases\":{\"hot\":{\"actions\":{\"rollover\":{\"max_size\":\"50gb\"}}}}}}";
        InputStream stream = new ByteArrayInputStream(policyJson.getBytes());

        when(mockLowClient.performRequest(any(Request.class))).thenReturn(mockResponse);

        manager.applyIlmPolicy("test-policy", stream);

        verify(mockLowClient).performRequest(any(Request.class));
    }

    @Test
    void rollover_callsRolloverWithConditions() throws Exception {
        manager.rollover("sec-host");

        verify(mockIndices).rollover(any(Function.class));
    }
}
