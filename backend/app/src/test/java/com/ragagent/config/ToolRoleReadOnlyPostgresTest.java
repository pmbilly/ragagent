package com.ragagent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.PgClusterLock;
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
 * P1-4 真 PG 证据：{@code ragagent_tool} 在只读事务下可查、不可写。
 *
 * <p>与 {@link TenantRlsPolicyPostgresTest} 共用 {@link PgClusterLock}：V12 的
 * {@code ALTER ROLE} 不能在并行 JVM 中同时执行。</p>
 */
class ToolRoleReadOnlyPostgresTest {

    private static final String DB = "ragagent_tool_ro_it";

    private static String baseUrl;
    private static String adminUrl;
    private static String dbUser;
    private static String dbPassword;
    private static PgClusterLock clusterLock;

    @BeforeAll
    static void migrate() throws Exception {
        clusterLock = PgClusterLock.acquire();
        String jdbc = System.getenv().getOrDefault("ZZ_PG_JDBC",
                "jdbc:postgresql://localhost:15432/RagAgent");
        dbUser = System.getenv().getOrDefault("ZZ_PG_USER", "postgres");
        dbPassword = System.getenv().getOrDefault("ZZ_PG_PASS", "postgres123!@#");
        baseUrl = jdbc.substring(0, jdbc.lastIndexOf('/'));
        assertThat(baseUrl).as("P1-4 真 PG 测试只允许本机数据库")
                .containsPattern("(localhost|127\\.0\\.0\\.1)");
        adminUrl = baseUrl + "/postgres";

        execute(adminUrl, "DROP DATABASE IF EXISTS " + DB);
        execute(adminUrl, "CREATE DATABASE " + DB);
        Flyway.configure()
                .dataSource(baseUrl + "/" + DB, dbUser, dbPassword)
                .locations("filesystem:" + Path.of("migrations/versioned").toAbsolutePath())
                .load()
                .migrate();
    }

    @AfterAll
    static void dropDatabase() throws Exception {
        try {
            if (adminUrl != null) {
                execute(adminUrl, "SELECT pg_terminate_backend(pid) FROM pg_stat_activity"
                        + " WHERE datname = '" + DB + "' AND pid <> pg_backend_pid()");
                execute(adminUrl, "DROP DATABASE IF EXISTS " + DB);
            }
        } finally {
            if (clusterLock != null) {
                clusterLock.close();
            }
        }
    }

    @Test
    @DisplayName("tool 角色：READ ONLY 事务可查 knowledge_bases，INSERT 被拒；越权表无权限")
    void toolRoleCanReadButNotWrite() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                baseUrl + "/" + DB, dbUser, dbPassword)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET ROLE ragagent_tool");
                statement.execute("BEGIN READ ONLY");
            }

            assertThat(count(connection, "SELECT count(*) FROM knowledge_bases"))
                    .as("tool 角色可读知识库表").isZero();

            assertThatThrownBy(() -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("INSERT INTO knowledge_bases (id, tenant_id, name)"
                            + " VALUES (910999, 910001, 'x')");
                }
            }).isInstanceOf(SQLException.class)
                    .hasMessageContaining("read-only");

            try (Statement statement = connection.createStatement()) {
                statement.execute("ROLLBACK");
                statement.execute("BEGIN READ ONLY");
            }
            assertThatThrownBy(() -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SELECT count(*) FROM users");
                }
            }).isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            try (Statement statement = connection.createStatement()) {
                statement.execute("ROLLBACK");
                statement.execute("RESET ROLE");
            }
        }
    }

    private static long count(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : -1;
        }
    }

    private static void execute(String url, String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, dbUser, dbPassword);
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
