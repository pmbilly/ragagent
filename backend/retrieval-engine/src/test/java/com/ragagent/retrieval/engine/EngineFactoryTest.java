package com.ragagent.retrieval.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.retrieval.api.VectorEngineTypes;
import com.ragagent.retrieval.api.VectorStoreView;
import com.ragagent.retrieval.engine.EngineFactory.EngineNotSupportedException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 引擎工厂：三种启用引擎（elasticsearch v8 / postgres / milvus）的构造与地址策略。
 *
 * <p>停用引擎在 {@link EngineFactory#findSpec(String)} 返回 null：构造即
 * {@link EngineNotSupportedException}，不静默回退。</p>
 */
class EngineFactoryTest {

    private record Captured(String method, String path, String body, String auth) {
    }

    private HttpServer server;
    private String base;
    private final List<Captured> captured = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] raw = exchange.getRequestBody().readAllBytes();
            captured.add(new Captured(exchange.getRequestMethod(),
                    exchange.getRequestURI().getPath(),
                    new String(raw, StandardCharsets.UTF_8),
                    exchange.getRequestHeaders().getFirst("Authorization")));
            String path = exchange.getRequestURI().getPath();
            String body;
            int status;
            if (exchange.getRequestMethod().equals("HEAD")) {
                body = "";
                status = 404;
            } else if (path.endsWith("/_mapping")) {
                body = "{\"xwrag_kb\":{\"mappings\":{\"properties\":"
                        + "{\"chunk_id\":{\"type\":\"keyword\"}}}}}";
                status = 200;
            } else {
                body = "{\"acknowledged\":true}";
                status = 200;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private VectorStoreView store(String engineType, ConnectionConfig cc, IndexConfig idx) {
        return new VectorStoreView(null, 0L, null, engineType, cc, idx);
    }

    private ConnectionConfig esConnection(String addr) {
        ConnectionConfig cc = new ConnectionConfig();
        cc.addr = addr;
        cc.username = "elastic";
        cc.password = "pwd";
        return cc;
    }

    @Test
    @DisplayName("ES v8：索引配置生效（settings 值转字符串）+ Basic Auth + 驱动自举")
    void buildsElasticsearch() {
        IndexConfig idx = new IndexConfig();
        idx.indexName = "xwrag_kb";
        idx.numberOfShards = 2;
        idx.numberOfReplicas = 1;

        KeywordsVectorHybridRetrieveEngineService svc = EngineFactory.createFromStore(
                store("elasticsearch", esConnection(base), idx), null);

        assertEquals("elasticsearch", svc.engineType());
        assertEquals(List.of("keywords", "vector"), svc.support());
        Captured put = captured.stream().filter(c -> c.method().equals("PUT"))
                .findFirst().orElseThrow();
        assertEquals("/xwrag_kb", put.path());
        assertEquals("{\"settings\":{\"number_of_shards\":\"2\",\"number_of_replicas\":\"1\"}}",
                put.body(), "v8 的 settings 是字符串");
        assertTrue(put.auth() != null && put.auth().startsWith("Basic "), "Basic Auth 带上");
        assertEquals("GET", captured.get(captured.size() - 1).method(), "构造尾部做 _mapping 探测");
    }

    @Test
    @DisplayName("地址策略：未知类型报 no SSRF address policy；ES/Milvus 检 addr；postgres 免检")
    void validatesAddressPolicy() {
        ConnectionConfig cc = new ConnectionConfig();
        assertEquals("vector store engine \"foo\" has no SSRF address policy",
                assertThrows(EngineNotSupportedException.class,
                        () -> EngineFactory.validateRuntimeVectorStoreAddresses(
                                store("foo", cc, null), recordingGuard(new CopyOnWriteArrayList<>())))
                        .getMessage());

        List<String> checked = new CopyOnWriteArrayList<>();
        SsrfGuard record = recordingGuard(checked);

        cc.addr = "http://127.0.0.1:9200";
        EngineFactory.validateRuntimeVectorStoreAddresses(store("elasticsearch", cc, null), record);
        assertEquals(List.of("http://127.0.0.1:9200"), checked, "ES 只检 addr");

        checked.clear();
        ConnectionConfig milvus = new ConnectionConfig();
        milvus.addr = "127.0.0.1:19530";
        EngineFactory.validateRuntimeVectorStoreAddresses(store("milvus", milvus, null), record);
        assertEquals(List.of("127.0.0.1:19530"), checked, "Milvus 检 addr");

        checked.clear();
        ConnectionConfig pg = new ConnectionConfig();
        pg.addr = "http://127.0.0.1:1";
        EngineFactory.validateRuntimeVectorStoreAddresses(store("postgres", pg, null), record);
        assertTrue(checked.isEmpty(), "postgres 免检");
    }

    @Test
    @DisplayName("注册表完整性：SPECS 精确等于契约 ALL（三种启用引擎）")
    void everyEnabledEngineIsRegistered() {
        Set<String> registered = new HashSet<>();
        for (String type : VectorEngineTypes.ALL) {
            assertTrue(EngineFactory.findSpec(type) != null, "未登记的引擎类型：" + type);
            registered.add(type);
        }
        assertEquals(VectorEngineTypes.ALL, registered);
    }

    @Test
    @DisplayName("停用引擎：构造直接报 unsupported，不静默回退")
    void disabledEnginesFailExplicitly() {
        for (String disabled : List.of("sqlite", "opensearch", "doris", "qdrant",
                "weaviate", "tencent_vectordb", "elasticsearch_v7")) {
            assertThrows(EngineNotSupportedException.class,
                    () -> EngineFactory.createFromStore(store(disabled, new ConnectionConfig(), null),
                            null), disabled);
        }
    }

    @Test
    @DisplayName("地址策略：SSRF 拒绝 → <label> failed SSRF validation；空地址放行")
    void rejectsBadAddress() {
        SsrfGuard rejecting = new SsrfGuard() {
            @Override
            public void validateURLForSSRF(String rawURL) {
                throw new IllegalArgumentException("blocked by SSRF policy: " + rawURL);
            }
        };
        ConnectionConfig cc = new ConnectionConfig();
        cc.addr = "http://169.254.169.254";
        assertEquals("vector store address failed SSRF validation: blocked by SSRF policy:"
                        + " http://169.254.169.254",
                assertThrows(EngineNotSupportedException.class,
                        () -> EngineFactory.validateRuntimeVectorStoreAddresses(
                                store("elasticsearch", cc, null), rejecting)).getMessage());

        ConnectionConfig empty = new ConnectionConfig();
        EngineFactory.validateRuntimeVectorStoreAddresses(store("elasticsearch", empty, null),
                rejecting);
    }

    @Test
    @DisplayName("postgres：工厂不构造运行实例，抛明确指引（由 app 装配复用 JDBC 件）")
    void postgresFailsHonestlyInFactory() {
        assertEquals("postgres retriever is served by the existing JDBC pieces"
                        + " (PgVectorRetrieveRepository / VectorStoreService), not by this factory",
                assertThrows(EngineNotSupportedException.class,
                        () -> EngineFactory.createFromStore(store("postgres",
                                new ConnectionConfig(), null), null))
                        .getMessage());
    }

    @Test
    @DisplayName("Milvus：REST v2 自持口径（addr 缺省 localhost:19530）；构造不拨号")
    void buildsMilvus() {
        ConnectionConfig milvus = new ConnectionConfig();
        milvus.addr = "127.0.0.1:19530";
        KeywordsVectorHybridRetrieveEngineService svc = EngineFactory.createFromStore(
                store("milvus", milvus, null), null);
        assertEquals("milvus", svc.engineType());
        assertEquals(List.of("keywords", "vector"), svc.support());
    }

    /** 只记录、不拒绝的守卫（观察被检查的地址）。 */
    private static SsrfGuard recordingGuard(List<String> checked) {
        return new SsrfGuard() {
            @Override
            public void validateURLForSSRF(String rawURL) {
                checked.add(rawURL);
            }
        };
    }
}
