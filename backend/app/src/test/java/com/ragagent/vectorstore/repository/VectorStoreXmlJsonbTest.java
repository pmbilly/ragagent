package com.ragagent.vectorstore.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.vectorstore.domain.VectorStore;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Task 3：XML 的 jsonb 双向映射——写入走参数 TypeHandler、读取走 resultMap TypeHandler。
 * 只断言非秘密字段（password/api_key 的加解密由既有契约测试覆盖）。
 */
@SpringBootTest
class VectorStoreXmlJsonbTest {

    private static final long TENANT = 10101L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private VectorStoreRepository repository;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    @Test
    @DisplayName("create → getById：connection_config/index_config jsonb 两向可往返")
    void jsonbRoundTrip() {
        VectorStore store = new VectorStore();
        store.setId(900001L);
        store.setTenantId(TENANT);
        store.setName("xml-jsonb");
        store.setEngineType("postgres");
        ConnectionConfig connection = new ConnectionConfig();
        connection.addr = "127.0.0.1:5432";
        connection.database = "ragagent";
        connection.version = "16.2";
        store.setConnectionConfig(connection);
        IndexConfig index = new IndexConfig();
        index.indexName = "ragagent_embeddings";
        index.numberOfShards = 3;
        store.setIndexConfig(index);

        assertThat(repository.create(store, OffsetDateTime.now())).isEqualTo(1);

        VectorStore read = repository.getById(TENANT, 900001L);
        assertThat(read).isNotNull();
        assertThat(read.getConnectionConfig().addr).isEqualTo("127.0.0.1:5432");
        assertThat(read.getConnectionConfig().database).isEqualTo("ragagent");
        assertThat(read.getConnectionConfig().version).isEqualTo("16.2");
        assertThat(read.getIndexConfig().indexName).isEqualTo("ragagent_embeddings");
        assertThat(read.getIndexConfig().numberOfShards).isEqualTo(3);

        read.setConnectionConfig(new ConnectionConfig());
        read.getConnectionConfig().addr = "127.0.0.1:6543";
        read.getConnectionConfig().version = "16.3";
        assertThat(repository.updateConnectionConfig(read)).isEqualTo(1);
        VectorStore updated = repository.getById(TENANT, 900001L);
        assertThat(updated.getConnectionConfig().addr).isEqualTo("127.0.0.1:6543");
        assertThat(updated.getConnectionConfig().version).isEqualTo("16.3");
    }
}
