package com.ragagent.retrieval.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.retrieval.engine.pgvector.PgVectorRetrieveRepository;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * pgvector 检索的显式租户谓词（raw JDBC 不受 TenantLine 保护，需要应用层兜底）。
 */
class PgVectorRetrieveRepositoryTenantTest {

    private static final long TENANT = 910001L;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("上下文存在：关键词检索 SQL 带 tenant_id 谓词与参数")
    void keywordsRetrieveCarriesTenantPredicate() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());
        PgVectorRetrieveRepository repo = new PgVectorRetrieveRepository(jdbc, null);
        TenantContext.set(TENANT, null, null, false, null, false);

        repo.keywordsRetrieve(new SearchParams(), List.of("kb-a"), List.of(), List.of(), 10, "q");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        org.mockito.Mockito.verify(jdbc).query(sql.capture(), any(RowMapper.class), args.capture());
        assertThat(sql.getValue()).contains("tenant_id = ? AND knowledge_base_id IN (?)");
        assertThat(args.getValue()).containsExactly(TENANT, "kb-a", "q", true);
    }

    @Test
    @DisplayName("无上下文（后台路径）：保持原 SQL，由 GUC/RLS 兜底")
    void backgroundPathKeepsSqlWithoutTenantPredicate() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());
        PgVectorRetrieveRepository repo = new PgVectorRetrieveRepository(jdbc, null);
        TenantContext.clear();

        repo.keywordsRetrieve(new SearchParams(), List.of("kb-a"), List.of(), List.of(), 10, "q");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(jdbc).query(sql.capture(), any(RowMapper.class),
                any(Object[].class));
        assertThat(sql.getValue()).doesNotContain("tenant_id");
    }
}
