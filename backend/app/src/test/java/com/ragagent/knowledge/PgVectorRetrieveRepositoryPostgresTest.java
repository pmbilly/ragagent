package com.ragagent.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.PgClusterLock;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.retrieval.engine.pgvector.PgVectorRetrieveRepository;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 真实 PGroonga 多语种契约；CI 与本机 localhost:15432 使用同一自建镜像。 */
class PgVectorRetrieveRepositoryPostgresTest {

    private static final String DB = "ragagent_pgroonga_it";
    private static final String KB = "201";
    private static String adminUrl;
    private static String user;
    private static String password;
    private static JdbcTemplate jdbc;
    private static PgVectorRetrieveRepository repo;
    private static PgClusterLock clusterLock;

    @BeforeAll
    static void migrateAndSeed() throws Exception {
        TenantContext.set(910003L, null, null, false, null, false);
        clusterLock = PgClusterLock.acquire();
        String jdbcUrl = System.getenv().getOrDefault("ZZ_PG_JDBC",
                "jdbc:postgresql://localhost:15432/RagAgent");
        user = System.getenv().getOrDefault("ZZ_PG_USER", "postgres");
        password = System.getenv().getOrDefault("ZZ_PG_PASS", "postgres123!@#");
        String base = jdbcUrl.substring(0, jdbcUrl.lastIndexOf('/'));
        assertThat(base).as("多语种集成测试只允许本机数据库")
                .containsPattern("(localhost|127\\.0\\.0\\.1)");
        adminUrl = base + "/" + DB;
        execute(base + "/postgres", "DROP DATABASE IF EXISTS " + DB);
        execute(base + "/postgres", "CREATE DATABASE " + DB);
        // 隔离模板库残留：本测试只允许迁移自己安装的扩展。
        execute(adminUrl, "DROP EXTENSION IF EXISTS pg_search CASCADE");
        Flyway.configure()
                .dataSource(adminUrl, user, password)
                .locations("filesystem:" + Path.of("migrations/versioned").toAbsolutePath())
                .load()
                .migrate();

        DriverManagerDataSource dataSource = new DriverManagerDataSource(adminUrl, user, password);
        jdbc = new JdbcTemplate(dataSource);
        repo = new PgVectorRetrieveRepository(jdbc, new DataSourceTransactionManager(dataSource));
        jdbc.update("INSERT INTO tenants (id, name, business) VALUES (910003, 'i18n', 'test')");
        jdbc.update("INSERT INTO knowledge_bases (id, name, tenant_id, embedding_model_id, "
                + "summary_model_id) VALUES (?, ?, ?, NULL, NULL)", Long.parseLong(KB), "i18n", 910003L);
        seed(1L, "ระบบรองรับการคืนเงินให้ลูกค้า");
        seed(2L, "Le service français traite les remboursements et les paramètres sous cinq jours.");
        seed(3L, "O reembolso será processado nas configurações em cinco dias úteis.");
        seed(4L, "El reembolso y la contraseña se procesan en la configuración.");
        seed(5L, "Возврат средств выполняется в течение пяти дней.");
        seed(6L, "中文关键词召回必须保持正常。");
        seed(7L, "全角订单号 ＡＢＣ１２３ 可以检索。");
        seed(8L, "PGroonga (PostgreSQL+Groonga) treats punctuation literally.");
        seed(9L, "Café précomposé");
        seed(10L, "Cafe\u0301 décomposé");
        seed(11L, "bruit sans rapport");
    }

    @AfterAll
    static void dropDatabase() throws Exception {
        try {
            if (adminUrl != null) {
                String base = adminUrl.substring(0, adminUrl.lastIndexOf('/'));
                execute(base + "/postgres", "SELECT pg_terminate_backend(pid) FROM pg_stat_activity"
                        + " WHERE datname = '" + DB + "' AND pid <> pg_backend_pid()");
                execute(base + "/postgres", "DROP DATABASE IF EXISTS " + DB);
            }
        } finally {
            TenantContext.clear();
            if (clusterLock != null) {
                clusterLock.close();
            }
        }
    }

    @Test
    void supportedLanguagesAndWidthNormalizationRecallExpectedChunk() {
        assertRecall("คืนเงิน", "1");
        assertRecall("FRANÇAIS", "2");
        assertRecall("reembolso", "3", "4");
        assertRecall("возврат", "5");
        assertRecall("关键词", "6");
        assertRecall("ABC123", "7");
    }

    @Test
    void latinAccentFoldingHandlesBothUnicodeFormsWithoutChangingContent() {
        assertRecall("francais", "2");
        assertRecall("parametres", "2");
        assertRecall("configuracoes", "3");
        assertRecall("contrasena", "4");
        assertRecall("configuracion", "4");
        assertThat(search("cafe").results()).extracting(hit -> hit.chunkId)
                .containsExactlyInAnyOrder("9", "10");
        assertThat(jdbc.queryForObject("SELECT content FROM embeddings WHERE chunk_id=9",
                String.class)).isEqualTo("Café précomposé");
        assertThat(jdbc.queryForObject("SELECT content FROM embeddings WHERE chunk_id=10",
                String.class)).isEqualTo("Cafe\u0301 décomposé");
    }

    @Test
    void queryOperatorsAreEscapedAndWhitespaceTermsKeepOrSemantics() {
        assertRecall("(PostgreSQL+Groonga)", "8");
        assertRecall("mot-absent remboursements", "2");
    }

    @Test
    void migrationInstallsOnlyPgroongaKeywordIndexAndScoresAreNormalized() {
        String index = jdbc.queryForObject(
                "SELECT pg_get_indexdef('embeddings_content_pgroonga'::regclass)", String.class);
        assertThat(index).contains("pgroonga", "TokenBigramSplitSymbolAlphaDigit", "normalizers",
                "NormalizerNFKC", "unify_latin_alphabet_with", "true")
                .doesNotContain("NormalizerNFKC150");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_extension WHERE extname='pgroonga'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_extension WHERE extname='pg_search'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_indexes "
                + "WHERE tablename='embeddings' AND indexname='embeddings_search_idx'",
                Integer.class)).isZero();

        assertThat(search("คืนเงิน").results()).allSatisfy(hit -> {
            assertThat(hit.score).isGreaterThan(0).isLessThan(1);
            assertThat(hit.matchType).isEqualTo(PgVectorRetrieveRepository.MATCH_KEYWORDS);
        });
    }

    private static void assertRecall(String query, String... expectedChunks) {
        assertThat(search(query).results()).extracting(hit -> hit.chunkId).contains(expectedChunks);
    }

    private static PgVectorRetrieveRepository.RetrieveResult search(String query) {
        return repo.keywordsRetrieve(new SearchParams(), List.of(KB), List.of(), List.of(), 10, query);
    }

    private static void seed(long chunkId, String content) {
        jdbc.update("INSERT INTO embeddings (id, source_id, source_type, chunk_id, knowledge_id, "
                + "knowledge_base_id, content, dimension, is_enabled, tenant_id) "
                + "VALUES (?, ?, 0, ?, ?, ?, ?, 0, TRUE, ?)",
                chunkId, Long.toString(chunkId), chunkId, chunkId + 100,
                Long.parseLong(KB), content, 910003L);
    }

    private static void execute(String url, String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
