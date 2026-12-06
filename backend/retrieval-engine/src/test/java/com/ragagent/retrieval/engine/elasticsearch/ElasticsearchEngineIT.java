package com.ragagent.retrieval.engine.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.retrieval.engine.EngineTypes;
import com.ragagent.retrieval.engine.EngineTypes.IndexInfo;
import com.ragagent.retrieval.engine.EngineTypes.RetrieveParams;
import com.ragagent.retrieval.engine.EngineTypes.RetrieveResult;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Elasticsearch v8 真实服务端集成（Testcontainers）：建索引映射 → 批量写 → 向量/关键词检索。
 *
 * <p>映射在读仓库前显式建立（驱动只建 settings，不建 dense_vector mapping）。</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ElasticsearchEngineIT {

    private static final int ES_PORT = 9200;
    private static final long AWAIT_TIMEOUT_MS = 30_000;

    private static final GenericContainer<?> ES = new GenericContainer<>(
            DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:8.19.0"))
            .withExposedPorts(ES_PORT)
            .withEnv("discovery.type", "single-node")
            .withEnv("xpack.security.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            .waitingFor(Wait.forHttp("/").forPort(ES_PORT).forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    private final String index = "ragagent_it_" + UUID.randomUUID().toString().substring(0, 8);
    private ElasticsearchV8RetrieveRepository repo;

    private static String baseUrl() {
        return "http://" + ES.getHost() + ":" + ES.getMappedPort(ES_PORT);
    }

    @BeforeAll
    void setUp() throws Exception {
        ES.start();
        createIndexWithMapping();
        IndexConfig idx = new IndexConfig();
        idx.indexName = index;
        idx.numberOfShards = 1;
        idx.numberOfReplicas = 0;
        repo = new ElasticsearchV8RetrieveRepository(baseUrl(), index, 1, 0, "", "", null);
    }

    @AfterAll
    void tearDown() {
        ES.stop();
    }

    private void createIndexWithMapping() throws Exception {
        String mapping = """
                {"mappings":{"properties":{
                  "source_id":{"type":"keyword"},
                  "source_type":{"type":"integer"},
                  "chunk_id":{"type":"keyword"},
                  "knowledge_id":{"type":"keyword"},
                  "knowledge_base_id":{"type":"keyword"},
                  "tag_id":{"type":"keyword"},
                  "content":{"type":"text"},
                  "is_enabled":{"type":"boolean"},
                  "embedding":{"type":"dense_vector","dims":3,"index":true,"similarity":"cosine"}
                }}}""";
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> resp = client.send(HttpRequest.newBuilder(
                        URI.create(baseUrl() + "/" + index))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(mapping, StandardCharsets.UTF_8))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("create index: " + resp.body()).isBetween(200, 299);
    }

    private static IndexInfo info(String chunkId, String kb, String knowledgeId) {
        IndexInfo i = new IndexInfo();
        i.chunkId = chunkId;
        i.sourceId = chunkId;
        i.content = "hello ragagent " + chunkId.substring(0, 4);
        i.knowledgeId = knowledgeId;
        i.knowledgeBaseId = kb;
        i.tagId = "";
        i.isEnabled = true;
        return i;
    }

    private static Map<String, Object> vectors(Object... idAndVectorPairs) {
        Map<String, float[]> map = new LinkedHashMap<>();
        for (int i = 0; i < idAndVectorPairs.length; i += 2) {
            map.put((String) idAndVectorPairs[i], (float[]) idAndVectorPairs[i + 1]);
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("embedding", map);
        return params;
    }

    private static RetrieveParams vectorParams(float[] embedding, List<String> kbs) {
        RetrieveParams p = new RetrieveParams();
        p.retrieverType = EngineTypes.RETRIEVER_VECTOR;
        p.embedding = embedding;
        p.topK = 5;
        p.threshold = 0.1;
        p.knowledgeBaseIds = kbs;
        return p;
    }

    private static List<RetrieveResult> awaitHits(Callable<List<RetrieveResult>> call,
                                                  String what) throws Exception {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            List<RetrieveResult> result = call.call();
            if (!result.get(0).results().isEmpty()) {
                return result;
            }
            Thread.sleep(300);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    @Test
    @DisplayName("真服务端：写两文档 → 向量检索按 kb 过滤 → 关键词检索命中")
    void endToEnd() throws Exception {
        String chunkA = UUID.randomUUID().toString();
        String chunkB = UUID.randomUUID().toString();
        repo.batchSave(List.of(info(chunkA, "kb1", "k1"), info(chunkB, "kb2", "k2")), vectors(
                chunkA, new float[] {1f, 0f, 0f},
                chunkB, new float[] {0f, 1f, 0f}));

        List<RetrieveResult> hits = awaitHits(
                () -> repo.retrieve(vectorParams(new float[] {1f, 0f, 0f}, List.of("kb1"))),
                "vector hit for kb1");
        assertThat(hits.get(0).results()).hasSize(1);
        assertThat(hits.get(0).results().get(0).chunkId).isEqualTo(chunkA);

        RetrieveParams keywords = new RetrieveParams();
        keywords.retrieverType = EngineTypes.RETRIEVER_KEYWORDS;
        keywords.query = "hello";
        keywords.topK = 5;
        assertThat(awaitHits(() -> repo.retrieve(keywords), "keyword hit").get(0).results())
                .isNotEmpty();
    }

    @Test
    @DisplayName("真服务端：按 kb 过滤只返回本 kb 的文档（跨 kb 不串）")
    void kbFilterIsolatesDocuments() throws Exception {
        String kbA = "iso-a-" + UUID.randomUUID();
        String kbB = "iso-b-" + UUID.randomUUID();
        String chunkA = UUID.randomUUID().toString();
        String chunkB = UUID.randomUUID().toString();
        repo.batchSave(List.of(info(chunkA, kbA, "k1"), info(chunkB, kbB, "k2")), vectors(
                chunkA, new float[] {1f, 0f, 0f},
                chunkB, new float[] {1f, 0f, 0f}));

        List<RetrieveResult> hits = awaitHits(
                () -> repo.retrieve(vectorParams(new float[] {1f, 0f, 0f}, List.of(kbA))),
                "isolated vector hit for kbA");

        assertThat(hits.get(0).results()).extracting(r -> r.chunkId).containsExactly(chunkA);
    }
}
