package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.retrieval.engine.CompositeRetrieveEngine;
import com.ragagent.retrieval.engine.EngineRegistry;
import com.ragagent.retrieval.engine.EngineTypes;
import com.ragagent.retrieval.engine.RetrieverEngineParams;
import com.ragagent.retrieval.engine.VectorStoreService;
import com.ragagent.retrieval.engine.pgvector.PgVectorEngineRepository;
import com.ragagent.retrieval.engine.pgvector.PgVectorRetrieveRepository;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/**
 * 检索引擎装配的钉子：
 * env-store 注册主体按 RETRIEVE_DRIVER 逐段生效、停用/未知驱动装配期即失败、
 * 重复类型注册失败只记日志（Register 的 error 分支语义）。
 */
class RetrievalEngineWiringConfigTest {

    /** 产品探测恒为 H2 的假 DataSource（不碰真库）。 */
    private PgVectorEngineRepository newAdapter() throws Exception {
        DataSource ds = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);
        when(meta.getDatabaseProductName()).thenReturn("H2");
        when(conn.getMetaData()).thenReturn(meta);
        when(ds.getConnection()).thenReturn(conn);
        return new PgVectorEngineRepository(mock(PgVectorRetrieveRepository.class),
                mock(VectorStoreService.class), ds);
    }

    @Test
    void postgresDriverRegistersEnvStoreEngine() throws Exception {
        EngineRegistry registry = new EngineRegistry(null, null);
        RetrievalEngineWiringConfig.registerEnvStores(registry,
                new String[] {"postgres"}, newAdapter(), null);

        var svc = registry.getRetrieveEngineService(EngineTypes.ENGINE_POSTGRES);
        assertThat(svc).isNotNull();
        assertThat(svc.support()).containsExactly(EngineTypes.RETRIEVER_KEYWORDS,
                EngineTypes.RETRIEVER_VECTOR);
    }

    @Test
    void emptyDriverRegistersNothing() throws Exception {
        EngineRegistry registry = new EngineRegistry(null, null);
        RetrievalEngineWiringConfig.registerEnvStores(registry, new String[] {""}, newAdapter(), null);

        assertThatThrownBy(() ->
                registry.getRetrieveEngineService(EngineTypes.ENGINE_POSTGRES))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void duplicateRegistrationIsLoggedNotThrown() throws Exception {
        EngineRegistry registry = new EngineRegistry(null, null);
        PgVectorEngineRepository adapter = newAdapter();
        // 两次装配都注册 postgres → 第二次 Register 报"already registered"，
        // 装配路径吞掉只记日志（Register failed 分支语义）
        RetrievalEngineWiringConfig.registerEnvStores(registry,
                new String[] {"postgres"}, adapter, null);
        assertThatCode(() -> RetrievalEngineWiringConfig.registerEnvStores(registry,
                new String[] {"postgres"}, adapter, null)).doesNotThrowAnyException();

        assertThat(registry.getRetrieveEngineService(EngineTypes.ENGINE_POSTGRES)).isNotNull();
    }

    @Test
    void disabledDriversFailAtAssemblyWithType() throws Exception {
        for (String disabled : List.of("sqlite", "opensearch", "doris", "qdrant",
                "weaviate", "tencent_vectordb", "elasticsearch_v7")) {
            EngineRegistry registry = new EngineRegistry(null, null);
            assertThatThrownBy(() -> RetrievalEngineWiringConfig.registerEnvStores(registry,
                    new String[] {disabled}, newAdapter(), null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(disabled);
        }
    }

    @Test
    void milvusDriverRegistersEnvStoreEngine() throws Exception {
        EngineRegistry registry = new EngineRegistry(null, null);
        // env 未配置 → 缺省口径（localhost:19530）；REST 客户端构造不拨号
        RetrievalEngineWiringConfig.registerEnvStores(registry,
                new String[] {"milvus"}, newAdapter(), null);
        var svc = registry.getRetrieveEngineService(EngineTypes.ENGINE_MILVUS);
        assertThat(svc).isNotNull();
        assertThat(svc.support()).containsExactly(EngineTypes.RETRIEVER_KEYWORDS,
                EngineTypes.RETRIEVER_VECTOR);
    }

    @Test
    void elasticsearchDriverWithoutAddrIsSkipped() throws Exception {
        // ELASTICSEARCH_ADDR 未配置 → 建客户端失败 → 只记日志（跳过不炸启动）
        EngineRegistry registry = new EngineRegistry(null, null);
        assertThatCode(() -> RetrievalEngineWiringConfig.registerEnvStores(registry,
                new String[] {"elasticsearch_v8"}, newAdapter(), null))
                .doesNotThrowAnyException();
        assertThat(registry.getAllRetrieveEngineServices()).isEmpty();
    }

    @Test
    void compositeCreateOverRegisteredEnvStoreWorks() throws Exception {
        EngineRegistry registry = new EngineRegistry(null, null);
        RetrievalEngineWiringConfig.registerEnvStores(registry,
                new String[] {"postgres"}, newAdapter(), null);
        CompositeRetrieveEngine composite = CompositeRetrieveEngine.create(registry,
                List.of(new RetrieverEngineParams(EngineTypes.RETRIEVER_VECTOR,
                        EngineTypes.ENGINE_POSTGRES)));
        assertThat(composite.supportRetriever(EngineTypes.RETRIEVER_VECTOR)).isTrue();
        assertThat(composite.supportRetriever(EngineTypes.RETRIEVER_KEYWORDS)).isFalse();
    }
}
