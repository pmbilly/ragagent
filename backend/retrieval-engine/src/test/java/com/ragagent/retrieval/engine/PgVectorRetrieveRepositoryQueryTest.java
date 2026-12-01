package com.ragagent.retrieval.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.retrieval.engine.pgvector.PgVectorRetrieveRepository;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** PGroonga 查询形状、归一化与空查询短路。 */
class PgVectorRetrieveRepositoryQueryTest {

    @BeforeEach
    void clearTenantBeforeTest() {
        TenantContext.clear();
    }

    @AfterEach
    void clearTenantAfterTest() {
        TenantContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void keywordUsesEscapedPgroongaOrQueryAndNfkc() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());
        PgVectorRetrieveRepository repo = new PgVectorRetrieveRepository(jdbc, null);

        repo.keywordsRetrieve(new SearchParams(), List.of("kb-a"), List.of(), List.of(), 10,
                "  ＡＢＣ\u3000(refund  ");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        org.mockito.Mockito.verify(jdbc).query(sql.capture(), any(RowMapper.class), args.capture());
        assertThat(sql.getValue()).contains("content &@~", "pgroonga_query_escape(term)",
                "pgroonga_score(tableoid, ctid)", "string_agg", "' OR '")
                .doesNotContain("paradedb", "|||");
        assertThat(args.getValue()).containsExactly("kb-a", "ABC (refund", true);
    }

    @Test
    void blankKeywordQueryDoesNotTouchDatabase() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PgVectorRetrieveRepository repo = new PgVectorRetrieveRepository(jdbc, null);

        PgVectorRetrieveRepository.RetrieveResult result = repo.keywordsRetrieve(new SearchParams(),
                List.of("kb-a"), List.of(), List.of(), 10, " \u3000\t");

        assertThat(result.results()).isEmpty();
        verifyNoInteractions(jdbc);
    }
}
