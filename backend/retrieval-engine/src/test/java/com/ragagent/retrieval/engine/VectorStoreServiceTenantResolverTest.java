package com.ragagent.retrieval.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.retrieval.spi.KnowledgeBaseTenantResolver;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Task 2：engine 的 KB 租户解析改走 {@link KnowledgeBaseTenantResolver}（retrieval.spi），
 * 不再直查 knowledge_bases。保留「同批必须同一租户 / 缺失 fail-closed」语义。
 */
class VectorStoreServiceTenantResolverTest {

    private static final KnowledgeBaseTenantResolver RESOLVER = kbId -> switch (kbId) {
        case "1", "3" -> 10L;
        case "2" -> 20L;
        default -> throw new IllegalStateException("知识库不存在: " + kbId);
    };

    private final VectorStoreService service = new VectorStoreService(nonPostgresJdbc(), RESOLVER);

    @Test
    @DisplayName("同批 KB 同租户：返回该租户")
    void sameTenantBatchReturnsTenant() {
        assertThat(service.requireTenantForKnowledgeBases(List.of("1", "3"))).isEqualTo(10L);
    }

    @Test
    @DisplayName("同批 KB 跨租户：拒绝")
    void crossTenantBatchRejected() {
        assertThatThrownBy(() -> service.requireTenantForKnowledgeBases(List.of("1", "2")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("同一批 embeddings 跨租户");
    }

    @Test
    @DisplayName("KB 不存在：fail-closed，不猜归属")
    void missingKnowledgeBaseFailsClosed() {
        assertThatThrownBy(() -> service.requireTenantForKnowledgeBases(List.of("1", "404")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("知识库不存在");
    }

    private static JdbcTemplate nonPostgresJdbc() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        DataSource ds = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);
        try {
            when(ds.getConnection()).thenReturn(conn);
            when(conn.getMetaData()).thenReturn(meta);
            when(meta.getDatabaseProductName()).thenReturn("H2");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        when(jdbc.getDataSource()).thenReturn(ds);
        return jdbc;
    }
}
