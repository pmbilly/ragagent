package com.ragagent.mcp.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.PgClusterLock;
import com.ragagent.framework.persistence.TenantAwareDataSource;
import com.ragagent.framework.persistence.TenantDatabaseBinding;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.mcp.domain.McpAuthConfig;
import com.ragagent.mcp.domain.McpAuthType;
import com.ragagent.mcp.domain.McpService;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * P0-1 真 PG 证据：MCP 建连的虚拟线程在目标租户作用域内访问 {@code mcp_oauth_clients}。
 *
 * <p>与 {@code TenantRlsPolicyPostgresTest} 的分工：那边证明策略层；这边证明
 * <b>应用路径</b>——{@code McpClientManager.runForTenant}（裸虚拟线程、无调用方上下文）
 * + {@code TenantAwareDataSource}（绑定 GUC）+ {@code SET ROLE ragagent_app}
 * （非属主、NOBYPASSRLS，FORCE RLS 生效）。</p>
 */
class McpOAuthTenantScopePostgresTest {

    private static final String DB = "ragagent_p0_it";
    private static final long TENANT_A = 910001L;
    private static final long TENANT_B = 910002L;

    private static String baseUrl;
    private static String adminUrl;
    private static String dbUser;
    private static String dbPassword;
    private static PgClusterLock clusterLock;
    private static TenantAwareDataSource dataSource;

    @BeforeAll
    static void migrateAndSeed() throws Exception {
        clusterLock = PgClusterLock.acquire();
        String jdbc = System.getenv().getOrDefault("ZZ_PG_JDBC",
                "jdbc:postgresql://localhost:15432/RagAgent");
        dbUser = System.getenv().getOrDefault("ZZ_PG_USER", "postgres");
        dbPassword = System.getenv().getOrDefault("ZZ_PG_PASS", "postgres123!@#");
        baseUrl = jdbc.substring(0, jdbc.lastIndexOf('/'));
        assertThat(baseUrl).as("P0 真 PG 测试只允许本机数据库")
                .containsPattern("(localhost|127\\.0\\.0\\.1)");
        adminUrl = baseUrl + "/postgres";

        execute(adminUrl, "DROP DATABASE IF EXISTS " + DB);
        execute(adminUrl, "CREATE DATABASE " + DB);

        Flyway.configure()
                .dataSource(baseUrl + "/" + DB, dbUser, dbPassword)
                .locations("filesystem:" + Path.of("migrations/versioned").toAbsolutePath())
                .load()
                .migrate();

        PGSimpleDataSource raw = new PGSimpleDataSource();
        raw.setUrl(baseUrl + "/" + DB);
        raw.setUser(dbUser);
        raw.setPassword(dbPassword);
        dataSource = new TenantAwareDataSource(raw);
        TenantDatabaseBinding.register(dataSource);

        // 建表后由属主/超级用户种服务与 client 行（RLS 之外）
        execute(baseUrl + "/" + DB, "INSERT INTO mcp_services (id, tenant_id, name, transport_type)"
                + " VALUES ('svc-a', " + TENANT_A + ", 'a', 'sse'),"
                + " ('svc-b', " + TENANT_B + ", 'b', 'sse'),"
                + " ('svc-own', " + TENANT_A + ", 'own', 'sse')");
        insertClient(baseUrl + "/" + DB, "cl-a", TENANT_A, "svc-a", "cid-a");
        insertClient(baseUrl + "/" + DB, "cl-b", TENANT_B, "svc-b", "cid-b");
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

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("裸虚拟线程 + runForTenant：GUC=目标租户，只读到本租户 client，写入受 RLS 约束")
    void backgroundConnectThreadReadsAndWritesOnlyTargetTenant() throws Exception {
        TenantContext.clear();
        TenantContextSnapshot caller = TenantContextSnapshot.capture();
        McpClientConfig config = config(TENANT_A);

        AtomicReference<String> guc = new AtomicReference<>();
        AtomicReference<List<String>> visible = new AtomicReference<>();
        AtomicReference<String> insertedTenant = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Thread worker = Thread.ofVirtual().name("p0-1-pg").start(() -> {
            try {
                McpClientManager.runForTenant(config, caller, () -> {
                    try (Connection connection = dataSource.getConnection()) {
                        try (Statement statement = connection.createStatement()) {
                            statement.execute("SET ROLE ragagent_app");
                        }
                        guc.set(queryString(connection,
                                "SELECT current_setting('app.tenant_id', true)"));
                        visible.set(queryList(connection,
                                "SELECT service_id FROM mcp_oauth_clients ORDER BY service_id"));

                        try (var ps = connection.prepareStatement(
                                "INSERT INTO mcp_oauth_clients (id, tenant_id, service_id,"
                                        + " client_id) VALUES (?, ?, ?, ?)")) {
                            ps.setString(1, "cl-own");
                            ps.setInt(2, (int) TENANT_A);
                            ps.setString(3, "svc-own");
                            ps.setString(4, "cid-own");
                            ps.executeUpdate();
                        }
                        insertedTenant.set(queryString(connection,
                                "SELECT tenant_id::text FROM mcp_oauth_clients"
                                        + " WHERE id = 'cl-own'"));

                        assertThatThrownBy(() -> {
                            try (var ps = connection.prepareStatement(
                                    "INSERT INTO mcp_oauth_clients (id, tenant_id, service_id,"
                                            + " client_id) VALUES (?, ?, ?, ?)")) {
                                ps.setString(1, "cl-cross");
                                ps.setInt(2, (int) TENANT_B);
                                ps.setString(3, "svc-cross");
                                ps.setString(4, "cid-cross");
                                ps.executeUpdate();
                            }
                        }).hasMessageContaining("row-level security");
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        worker.join();
        if (failure.get() != null) {
            throw new AssertionError("建连作用域内失败", failure.get());
        }

        assertThat(guc.get()).as("T = C = G").isEqualTo(String.valueOf(TENANT_A));
        assertThat(visible.get()).as("只看到本租户的 client").containsExactly("svc-a");
        assertThat(insertedTenant.get()).isEqualTo(String.valueOf(TENANT_A));
        assertThat(TenantContext.currentTenantId()).as("退出后恢复为空").isNull();
    }

    private static McpClientConfig config(long tenantId) {
        McpService service = new McpService();
        service.setId("svc-a");
        service.setTenantId(tenantId);
        service.setName("svc-a");
        McpAuthConfig auth = new McpAuthConfig();
        auth.setAuthType(McpAuthType.OAUTH);
        service.setAuthConfig(auth);
        return new McpClientConfig(service, tenantId, null, null, null);
    }

    private static String queryString(Connection connection, String sql) throws Exception {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static List<String> queryList(Connection connection, String sql) throws Exception {
        List<String> values = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    private static void insertClient(String url, String id, long tenantId,
                                     String serviceId, String clientId) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, dbUser, dbPassword);
             var ps = connection.prepareStatement(
                     "INSERT INTO mcp_oauth_clients (id, tenant_id, service_id, client_id)"
                             + " VALUES (?, ?, ?, ?)")) {
            ps.setString(1, id);
            ps.setInt(2, (int) tenantId);
            ps.setString(3, serviceId);
            ps.setString(4, clientId);
            ps.executeUpdate();
        }
    }

    private static void execute(String url, String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, dbUser, dbPassword);
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
