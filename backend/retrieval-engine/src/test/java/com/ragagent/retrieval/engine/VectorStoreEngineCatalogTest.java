package com.ragagent.retrieval.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.VectorEngineTypes;
import com.ragagent.retrieval.api.VectorStoreEngineRules;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 控制面规则由引擎注册表提供：三种启用引擎有规则、停用/未知返回 null，
 * 描述与 {@link EngineDescriptorCatalog} 同源。
 */
class VectorStoreEngineCatalogTest {

    private final VectorStoreEngineCatalog catalog = new VectorStoreEngineCatalog(new SsrfGuard());

    private static final List<String> ENGINES = List.of(
            EngineTypes.ENGINE_ELASTICSEARCH,
            EngineTypes.ENGINE_POSTGRES,
            EngineTypes.ENGINE_MILVUS);

    @Test
    void everyEnabledEngineHasRules() {
        for (String engine : ENGINES) {
            assertNotNull(catalog.rulesFor(engine), engine);
        }
        assertEquals(VectorEngineTypes.ALL.size(), ENGINES.size());
    }

    @Test
    void disabledAndUnknownEnginesHaveNoRules() {
        for (String disabled : List.of("sqlite", "opensearch", "doris", "qdrant",
                "weaviate", "tencent_vectordb", "elasticsearch_v7", "nope")) {
            assertNull(catalog.rulesFor(disabled), disabled);
        }
        assertNull(catalog.rulesFor(null));
    }

    @Test
    void elasticsearchRequiresAddr() {
        VectorStoreEngineRules rules = catalog.rulesFor(EngineTypes.ENGINE_ELASTICSEARCH);
        assertEquals("addr", rules.requiredFields().get(0).field());
        assertEquals("elasticsearch", rules.requiredFields().get(0).engine());
        assertTrue(rules.requiredFields().get(0).satisfied().test(config("http://es:9200")));
    }

    @Test
    void postgresAcceptsDefaultConnectionOrAddr() {
        VectorStoreEngineRules rules = catalog.rulesFor(EngineTypes.ENGINE_POSTGRES);
        assertEquals("addr or use_default_connection", rules.requiredFields().get(0).field());
        ConnectionConfig defaultConnection = new ConnectionConfig();
        defaultConnection.useDefaultConnection = true;
        assertTrue(rules.requiredFields().get(0).satisfied().test(defaultConnection));
        assertTrue(rules.requiredFields().get(0).satisfied().test(config("postgres:5432")));
        assertEquals(true, rules.addressFields().isEmpty());
    }

    @Test
    void descriptorsComeFromSingleSource() {
        assertEquals(EngineDescriptorCatalog.all(), catalog.descriptors());
    }

    private static ConnectionConfig config(String addr) {
        ConnectionConfig c = new ConnectionConfig();
        c.addr = addr;
        return c;
    }
}
