package com.bigdata.sec.common.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;

import java.util.Arrays;

public class EsClientFactory {

    public record EsClients(ElasticsearchClient highClient, RestClient lowClient) {}

    public static EsClients createClients(String hosts) {
        HttpHost[] httpHosts = Arrays.stream(hosts.split(","))
            .map(h -> HttpHost.create(h.trim()))
            .toArray(HttpHost[]::new);

        RestClient restClient = RestClient.builder(httpHosts)
            .setRequestConfigCallback(b -> b.setConnectTimeout(10000).setSocketTimeout(60000))
            .build();

        RestClientTransport transport = new RestClientTransport(restClient, new JacksonJsonpMapper());
        return new EsClients(new ElasticsearchClient(transport), restClient);
    }
}
