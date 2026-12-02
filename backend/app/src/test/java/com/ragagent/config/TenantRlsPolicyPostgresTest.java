package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 真 PostgreSQL 的 RLS 隔离矩阵：把 V1~V12 全链迁到**独立临时库**，
 * 用 {@code SET ROLE} 在 superuser 连接上切换成 app/tool/owner 身份
 * （{@code current_user} 变化后 RLS 生效，且不需要给角色设置 LOGIN/密码）。
 *
 * <p>只允许本机库（host 必须是 localhost/127.0.0.1）——避免把测试角色/临时库带到远端。
 * 库不可达时直接失败，不用 {@code Assumptions} 跳过（与录制测试同口径）。</p>
 */
class TenantRlsPolicyPostgresTest {

    private static final String DB = "ragagent_rls_it";
    private static final String[] MIGRATIONS = {"migrations/versioned"};

    private static String adminUrl;
    private static String user;
    private static String password;

    private static com.ragagent.PgClusterLock clusterLock;

    @BeforeAll
    static void migrateAndSeed() throws Exception {
        clusterLock = com.ragagent.PgClusterLock.acquire();
        String jdbc = System.getenv().getOrDefault("ZZ_PG_JDBC",
                "jdbc:postgresql://localhost:15432/RagAgent");
        user = System.getenv().getOrDefault("ZZ_PG_USER", "postgres");
        password = System.getenv().getOrDefault("ZZ_PG_PASS", "postgres123!@#");
        String base = jdbc.substring(0, jdbc.lastIndexOf('/'));
        assertThat(base).as("RLS 集成测试只允许本机数据库（避免影响远端角色）")
                .containsPattern("(localhost|127\\.0\\.0\\.1)");
        adminUrl = base + "/" + DB;

        execute(base + "/postgres", "DROP DATABASE IF EXISTS " + DB);
        execute(base + "/postgres", "CREATE DATABASE " + DB);

        Flyway.configure()
                .dataSource(adminUrl, user, password)
                .locations("filesystem:" + Path.of(MIGRATIONS[0]).toAbsolutePath())
                .load()
                .migrate();
        seed();
    }

    @AfterAll
    static void dropDatabase() throws Exception {
        try {
            if (adminUrl == null) {
                return;
            }
            String base = adminUrl.substring(0, adminUrl.lastIndexOf('/'));
            execute(base + "/postgres", "SELECT pg_terminate_backend(pid) FROM pg_stat_activity"
                    + " WHERE datname = '" + DB + "' AND pid <> pg_backend_pid()");
            execute(base + "/postgres", "DROP DATABASE IF EXISTS " + DB);
        } finally {
            if (clusterLock != null) {
                clusterLock.close();
            }
        }
    }

    private static void seed() throws SQLException {
        execute(adminUrl, """
                INSERT INTO tenants (id, name, business) VALUES (910001, 'A', 'b'), (910002, 'B', 'b');
                INSERT INTO knowledge_bases (id, name, tenant_id, embedding_model_id, summary_model_id)
                VALUES (910101, 'kb-a', 910001, 910601, 910601), (910102, 'kb-b', 910002, 910601, 910601);
                INSERT INTO knowledges (id, tenant_id, knowledge_base_id, type, title, source)
                VALUES (910201, 910001, 910101, 'document', 't', 's'),
                       (910202, 910002, 910102, 'document', 't', 's');
                INSERT INTO chunks (id, tenant_id, knowledge_base_id, knowledge_id, content, chunk_index,
                                    start_at, end_at)
                VALUES (910301, 910001, 910101, 910201, 'a', 0, 0, 1),
                       (910302, 910002, 910102, 910202, 'b', 0, 0, 1);
                INSERT INTO skills (id, slug, name, content, tenant_id)
                VALUES (910401, 'a', 'a', 'x', 910001), (910402, 'bi', 'bi', 'x', NULL);
                INSERT INTO users (id, username, email, password_hash)
                VALUES (910501, 'u', 'u@example.com', 'h');
                INSERT INTO tenant_api_keys (id, name, key_hash, scope_type, tenant_id, full_access)
                VALUES (1, 'tenant-key', 'h1', 'tenant', 910001, true),
                       (2, 'platform-key', 'h2', 'platform', NULL, false);
                """);
    }

    private static void execute(String url, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static long count(String role, String tenant, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(adminUrl, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute("SET ROLE " + role);
            statement.execute("SET app.tenant_id = '" + tenant + "'");
            try (ResultSet rs = statement.executeQuery(sql)) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long affected(String role, String tenant, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(adminUrl, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute("SET ROLE " + role);
            statement.execute("SET app.tenant_id = '" + tenant + "'");
            return statement.executeUpdate(sql);
        }
    }

    private static void executeAs(String role, String tenant, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(adminUrl, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute("SET ROLE " + role);
            statement.execute("SET app.tenant_id = '" + tenant + "'");
            statement.execute(sql);
        }
    }

    @Test
    @DisplayName("A 类：只读/改/删本租户，写他租户被拒")
    void tenantIsolation() throws SQLException {
        assertThat(count("ragagent_app", "910001", "SELECT count(*) FROM knowledge_bases")).isEqualTo(1);
        assertThat(count("ragagent_app", "910001",
                "SELECT count(*) FROM knowledge_bases WHERE id = 910102")).isZero();
        assertThat(count("ragagent_app", "910001", "SELECT count(*) FROM chunks")).isEqualTo(1);
        assertThat(affected("ragagent_app", "910001",
                "UPDATE knowledges SET title = 'x' WHERE id = 910202")).isZero();
        assertThat(affected("ragagent_app", "910001",
                "DELETE FROM knowledges WHERE id = 910202")).isZero();

        assertThatThrownBy(() -> executeAs("ragagent_app", "910001",
                "INSERT INTO knowledges (id, tenant_id, knowledge_base_id, type, title, source)"
                        + " VALUES (910299, 910002, 910102, 'document', 't', 's')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("row-level security");
    }

    @Test
    @DisplayName("B 类：可读内置，不可写内置/不可见他租户私有")
    void sharedDirectory() throws SQLException {
        assertThat(count("ragagent_app", "910001", "SELECT count(*) FROM skills")).isEqualTo(2);
        assertThat(count("ragagent_app", "910001",
                "SELECT count(*) FROM skills WHERE id = 910401")).isEqualTo(1);
        assertThat(affected("ragagent_app", "910001",
                "UPDATE skills SET name = 'x' WHERE id = 910402")).isZero();
        assertThatThrownBy(() -> executeAs("ragagent_app", "910001",
                "INSERT INTO skills (id, slug, name, content, tenant_id)"
                        + " VALUES (910499, 'x', 'x', 'x', NULL)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("row-level security");
    }

    @Test
    @DisplayName("D 类：普通租户不可见，system 可读；空上下文为空集")
    void globalAndContextless() throws SQLException {
        assertThat(count("ragagent_app", "910001", "SELECT count(*) FROM users")).isZero();
        assertThat(count("ragagent_app", "910001", "SELECT count(*) FROM tenant_api_keys")).isEqualTo(1);
        assertThat(count("ragagent_app", "", "SELECT count(*) FROM knowledge_bases")).isZero();
        assertThat(count("ragagent_app", "system", "SELECT count(*) FROM users")).isEqualTo(1);
        assertThat(count("ragagent_app", "system", "SELECT count(*) FROM tenants")).isEqualTo(2);
        assertThatThrownBy(() -> executeAs("ragagent_app", "abc",
                "SELECT count(*) FROM knowledge_bases"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("invalid input syntax");
    }

    @Test
    @DisplayName("tool：只读三表、无 system 资格、不可写")
    void toolRole() throws SQLException {
        assertThat(count("ragagent_tool", "910001", "SELECT count(*) FROM knowledge_bases")).isEqualTo(1);
        assertThat(count("ragagent_tool", "system", "SELECT count(*) FROM knowledge_bases")).isZero();
        assertThatThrownBy(() -> executeAs("ragagent_tool", "910001",
                "SELECT count(*) FROM users"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> executeAs("ragagent_tool", "910001",
                "INSERT INTO chunks (id, tenant_id, knowledge_base_id, knowledge_id, content,"
                        + " chunk_index, start_at, end_at)"
                        + " VALUES (910399, 910001, 910101, 910201, 'x', 0, 0, 1)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("permission denied");
    }

    @Test
    @DisplayName("owner：FORCE RLS 生效，system 可跨租户")
    void ownerForcedByPolicy() throws SQLException {
        assertThat(count("ragagent_owner", "910001", "SELECT count(*) FROM knowledge_bases")).isEqualTo(1);
        assertThat(count("ragagent_owner", "system", "SELECT count(*) FROM knowledge_bases")).isEqualTo(2);
    }

    @Test
    @DisplayName("五列已收紧为 NOT NULL")
    void tenantColumnsNotNull() {
        assertThatThrownBy(() -> executeAs("ragagent_app", "system",
                "INSERT INTO embeddings (source_id, source_type, knowledge_base_id, dimension)"
                        + " VALUES ('src-x', 0, 910101, 2)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("null value in column");

    }
}
