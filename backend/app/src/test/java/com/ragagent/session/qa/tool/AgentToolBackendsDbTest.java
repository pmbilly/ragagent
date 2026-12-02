package com.ragagent.session.qa.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 工具接线批的适配器冒烟（H2 真实库）：grep_chunks 的 scope/regex/计数回填、
 * 分页 total、标签聚合——这些是新写的 SQL/映射面，此前零覆盖。
 *
 * <p>SQL 方言：PG {@code ~*} / H2 {@code REGEXP_LIKE(...,'i')}（见
 * {@code AgentToolBackends.regexDialect}）。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class AgentToolBackendsDbTest {

    private static final long TENANT = 10077L;

    @Autowired
    private AgentToolBackends backends;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void tenantContext() {
        com.ragagent.framework.tenant.TenantContext.set(TENANT, null, null, false, null, false);
    }

    @org.junit.jupiter.api.AfterEach
    void clearTenantContext() {
        com.ragagent.framework.tenant.TenantContext.clear();
    }

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        jdbc.update("INSERT INTO tenants (id, name, description, business, status) "
                + "VALUES (?, 'tools-tenant', '', '', 'active')", TENANT);
        jdbc.update("INSERT INTO knowledge_bases (id, name, tenant_id, type, description, "
                + "creator_id, chunking_config, embedding_model_id, summary_model_id, "
                + "created_at, updated_at) VALUES "
                + "(107701, 'atb kb', ?, 'document', '', NULL, '{}', NULL, NULL, "
                + "'2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00')", TENANT);
        jdbc.update("INSERT INTO knowledges (id, tenant_id, knowledge_base_id, type, title, "
                + "description, source, parse_status, enable_status) VALUES "
                + "('107702', ?, '107701', 'document', '图片素材', '', 'file', 'completed', 'enabled'), "
                + "('107703', ?, '107701', 'document', '其他文档', '', 'file', 'completed', 'enabled')",
                TENANT, TENANT);
        insertChunk("107704", "107702", "这里介绍图片素材的处理", true, 0);
        insertChunk("107705", "107702", "另一个图片相关段落（禁用）", false, 1);
        insertChunk("107706", "107703", "图片也出现在这里", true, 0);
        jdbc.update("INSERT INTO knowledge_tag_relations (knowledge_id, tag_id) VALUES "
                + "('107702', '107707'), ('107702', '107708')");
    }

    private void insertChunk(String id, String knowledgeId, String content, boolean enabled, int index) {
        jdbc.update("INSERT INTO chunks (id, seq_id, tenant_id, knowledge_id, knowledge_base_id, "
                + "content, chunk_type, is_enabled, flags, status, chunk_index, start_at, end_at, "
                + "metadata, created_at, updated_at) VALUES "
                + "(?, ?, ?, ?, '107701', ?, 'text', ?, 1, 2, ?, 0, 0, '{}', "
                + "'2026-09-01 08:00:00+00', '2026-09-01 08:00:00+00')",
                id, System.nanoTime(), TENANT, knowledgeId, content, enabled, index);
    }

    /** 定向 scope（knowledge_id IN）：只回该 knowledge 的 enabled 命中 + 计数回填。 */
    @Test
    void grepSearchScopesByKnowledgeAndBackfillsCounts() {
        var rows = backends.grepChunkSearch().search(
                List.of("图片"), List.of(), List.of("107702"), List.of(), Map.of());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).id).isEqualTo("107704");
        assertThat(rows.get(0).knowledgeId).isEqualTo("107702");
        assertThat(rows.get(0).knowledgeTitle).isEqualTo("图片素材");
        // 计数回填是 enabled 口径（不含禁用的 atb-c2）
        assertThat(rows.get(0).totalChunkCount).isEqualTo(1);
    }

    /** whole-KB scope（kb + tenant 对）：跨 knowledge 命中，各自计数。 */
    @Test
    void grepSearchScopesByKbTenantPair() {
        var rows = backends.grepChunkSearch().search(
                List.of("图片"), List.of("107701"), List.of(), List.of(),
                Map.of("107701", TENANT));
        assertThat(rows).extracting(r -> r.id).containsExactlyInAnyOrder("107704", "107706");
        assertThat(rows).allSatisfy(r -> assertThat(r.totalChunkCount).isEqualTo(1));
    }

    /** 无有效 scope（kbTenantMap 缺租户对）→ 空表（两处入口都早退）。 */
    @Test
    void grepSearchWithoutValidScopeReturnsEmpty() {
        assertThat(backends.grepChunkSearch().search(
                List.of("图片"), List.of("107701"), List.of(), List.of(), Map.of())).isEmpty();
        assertThat(backends.grepChunkSearch().search(
                List.of("图片"), List.of(), List.of(), List.of(), Map.of())).isEmpty();
    }

    /** 分页（text+faq + enabled）+ total。 */
    @Test
    void pagedChunksAndTotals() {
        var page = backends.pagedChunks().listPaged(TENANT, "107702", 1, 10);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.chunks()).extracting(c -> c.id()).containsExactly("107704");
        assertThat(backends.chunkInfoBackend().totalChunks(TENANT, "107702")).isEqualTo(1);
        assertThat(backends.chunkInfoBackend().faqChunkById("107704")).isNotNull();
    }

    /** 受控 SQL 执行器：只接受查询；非 SELECT 在 JDBC 层被拒（只读/查询入口）。 */
    @Test
    void sqlQueryExecutorRejectsNonSelect() {
        var exec = backends.sqlQueryExecutor();

        assertThat(exec.query("SELECT 1 AS one").rows()).isNotEmpty();
        org.assertj.core.api.Assertions
                .assertThatThrownBy(() -> exec.query("INSERT INTO system_settings (key) VALUES ('x')"))
                .isInstanceOf(RuntimeException.class);
    }

    /** database_query 的行扫描：列名有序 + 值类型约定（整型→Long、布尔→Boolean）。 */
    @Test
    void sqlQueryExecutorScansColumnsAndRows() {
        var result = backends.sqlQueryExecutor().query(
                "SELECT id, chunk_index, is_enabled FROM chunks WHERE id = 107704");
        // H2 未加引号的标识符返回大写列标签，PG（生产）返回小写——按大小写不敏感断言
        assertThat(result.columns()).map(String::toLowerCase)
                .containsExactly("id", "chunk_index", "is_enabled");
        assertThat(result.rows()).hasSize(1);
        assertThat(result.rows().get(0).get(0)).isEqualTo(107704L);
        assertThat(result.rows().get(0).get(1)).isInstanceOf(Long.class);
        assertThat(result.rows().get(0).get(2)).isInstanceOf(Boolean.class);
    }

    /** 标签聚合（knowledge_tag_relations → Map<knowledgeID, List<TagView>>）。 */
    @Test
    void fetchTagsAggregates() {
        var tags = backends.knowledgeInfoReader().fetchTags(List.of("107702", "107703"));
        assertThat(tags.get("107702")).extracting(t -> t.id())
                .containsExactlyInAnyOrder("107707", "107708");
        assertThat(tags).doesNotContainKey("107703");
    }
}
