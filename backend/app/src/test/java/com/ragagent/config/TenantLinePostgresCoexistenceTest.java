package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 真 PostgreSQL 上的「整机共存」：完整 Spring 上下文（Flyway 全链 + TenantLine auto +
 * 租户感知 DataSource），验证知识库仓储在插件开启后仍按租户隔离。
 *
 * <p>与 {@link TenantRlsPolicyPostgresTest} 分工：那边用裸 JDBC 证明策略层；
 * 这边走应用真实装配，证明 MyBatis 插件与现有仓储/守卫共存。库不可达直接失败。</p>
 */
@SpringBootTest(properties = {
        "ragagent.persistence.tenant-line=auto",
        "spring.flyway.enabled=true"
})
class TenantLinePostgresCoexistenceTest {

    private static final String DB = "ragagent_tenantline_it";
    private static final long TENANT_A = 910001L;
    private static final long TENANT_B = 910002L;
    private static final long KB_A = 910101L;
    private static final long KB_B = 910102L;

    private static String baseUrl;
    private static String adminUrl;
    private static String dbUser;
    private static String dbPassword;
    private static com.ragagent.PgClusterLock clusterLock;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private KnowledgeBaseRepository knowledgeBases;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) throws Exception {
        clusterLock = com.ragagent.PgClusterLock.acquire();
        String jdbcUrl = System.getenv().getOrDefault("ZZ_PG_JDBC",
                "jdbc:postgresql://localhost:15432/RagAgent");
        dbUser = System.getenv().getOrDefault("ZZ_PG_USER", "postgres");
        dbPassword = System.getenv().getOrDefault("ZZ_PG_PASS", "postgres123!@#");
        baseUrl = jdbcUrl.substring(0, jdbcUrl.lastIndexOf('/'));
        assertThat(baseUrl).as("共存测试只允许本机数据库")
                .containsPattern("(localhost|127\\.0\\.0\\.1)");
        adminUrl = baseUrl + "/postgres";

        execute(adminUrl, "DROP DATABASE IF EXISTS " + DB);
        execute(adminUrl, "CREATE DATABASE " + DB);

        registry.add("spring.datasource.url", () -> baseUrl + "/" + DB);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", () -> dbUser);
        registry.add("spring.datasource.password", () -> dbPassword);
        registry.add("spring.flyway.locations",
                () -> "filesystem:" + Path.of("migrations/versioned").toAbsolutePath());
    }

    @AfterAll
    static void dropDatabase() throws Exception {
        try {
            if (adminUrl == null) {
                return;
            }
            execute(adminUrl, "SELECT pg_terminate_backend(pid) FROM pg_stat_activity"
                    + " WHERE datname = '" + DB + "' AND pid <> pg_backend_pid()");
            execute(adminUrl, "DROP DATABASE IF EXISTS " + DB);
        } finally {
            if (clusterLock != null) {
                clusterLock.close();
            }
        }
    }

    private static void execute(String url, String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, dbUser, dbPassword);
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO tenants (id, name, business) VALUES (?, 'A', 'b'), (?, 'B', 'b')"
                + " ON CONFLICT (id) DO NOTHING", TENANT_A, TENANT_B);
        insertKb(KB_A, TENANT_A);
        insertKb(KB_B, TENANT_B);
    }

    private void insertKb(long id, long tenantId) {
        jdbc.update("INSERT INTO knowledge_bases"
                + " (id, name, tenant_id, embedding_model_id, summary_model_id)"
                + " VALUES (?, ?, ?, 1, 1) ON CONFLICT (id) DO NOTHING", id, "name-" + id, tenantId);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM knowledge_bases WHERE id IN (?, ?)", KB_A, KB_B);
        TenantContext.clear();
    }

    @Test
    @DisplayName("插件开启后：A 只见自己的 KB，按 B 的 id 查为空")
    void tenantLineIsolatesKnowledgeBases() {
        TenantContext.set(TENANT_A, null, null, false, null, false);

        KnowledgeBase mine = knowledgeBases.findById(KB_A);
        assertThat(mine).isNotNull();
        assertThat(mine.getTenantId()).isEqualTo(TENANT_A);

        assertThat(knowledgeBases.findById(KB_B)).isNull();
        assertThat(knowledgeBases.listAll()).extracting(KnowledgeBase::getId)
                .containsExactly(KB_A);
    }

    @Test
    @DisplayName("切换租户：B 只见 B，不能读 A")
    void switchTenantSeesOnlyOwn() {
        TenantContext.set(TENANT_B, null, null, false, null, false);

        assertThat(knowledgeBases.findById(KB_B)).isNotNull();
        assertThat(knowledgeBases.findById(KB_A)).isNull();
    }
}
