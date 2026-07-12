## Checklist

1. ADD spring-boot-starter-data-elasticsearch to bigdata-sec-common/pom.xml
2. Verify spring.elasticsearch.* properties in application config
3. REMOVE EsClientConfig.java
4. Create SecEventDocument.java @Document class
5. Verify DeltaMiningExecutor injection works (auto-configured ElasticsearchClient)
6. Compile verify

## Validation

```bash
cd bigdata-sec-core && mvn compile -q
```
