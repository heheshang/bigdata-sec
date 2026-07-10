package com.bigdata.sec.common.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Time;
import org.elasticsearch.client.Request;
import org.elasticsearch.client.RestClient;

import java.io.IOException;
import java.io.InputStream;

public class EsIndexManager {

    private final ElasticsearchClient client;
    private final RestClient lowClient;

    public EsIndexManager(ElasticsearchClient client, RestClient lowClient) {
        this.client = client;
        this.lowClient = lowClient;
    }

    public void applyIndexTemplate(String name, InputStream mappingJson) throws IOException {
        try (mappingJson) {
            Request req = new Request("PUT", "/_index_template/" + name);
            req.setJsonEntity(new String(mappingJson.readAllBytes()));
            lowClient.performRequest(req);
        }
    }

    public void applyIlmPolicy(String name, InputStream policyJson) throws IOException {
        try (policyJson) {
            Request req = new Request("PUT", "/_ilm/policy/" + name);
            req.setJsonEntity(new String(policyJson.readAllBytes()));
            lowClient.performRequest(req);
        }
    }

    public void bootstrapIndex(String alias) throws Exception {
        String indexName = alias + "-000001";
        boolean exists = client.indices().exists(r -> r.index(indexName)).value();
        if (!exists) {
            client.indices().create(r -> r
                .index(indexName)
                .aliases(alias, a -> a.isWriteIndex(true))
            );
        }
    }

    public void rollover(String alias) throws Exception {
        client.indices().rollover(r -> r
            .alias(alias)
            .conditions(c -> c
                .maxSize("50gb")
                .maxAge(Time.of(t -> t.time("1d")))
            )
        );
    }
}
