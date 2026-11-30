package com.ragagent.persistence;

import com.ragagent.arch.SourceRoots;
import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 真实 PostgreSQL 隔离测试的共享基座（单容器/单库，两个 IT 类共用）。
 *
 * <p><b>镜像</b>：{@code ragagent/postgres:17-pgvector-pgroonga}——与 docker-compose.yml
 * 部署完全一致（V1 需要 PGroonga + pgvector，普通 postgres 镜像不等价，不得替换）。</p>
 *
 * <p><b>初始化顺序</b>（对应生产语义）：</p>
 * <ol>
 *   <li>容器以管理员账号起库（compose 的 POSTGRES_USER=postgres）；</li>
 *   <li>以管理员连接跑 <b>完整 Flyway 迁移</b>（{@code migrations/versioned} V1–V12）——
 *       生产由 {@code flyway.user = DB_OWNER_USER}（缺省管理员账号）在应用启动期执行，
 *       测试同口径；禁止 TestSchema/H2/手写建表替代；</li>
 *   <li>V12 创建的 {@code ragagent_app}/{@code ragagent_tool}/{@code ragagent_owner}
 *       三个 NOLOGIN 角色按部署语义启用 LOGIN 并设密码——生产由部署脚本做同样的事。</li>
 * </ol>
 *
 * <p><b>隔离测试的连接链路</b>：应用角色连接走真实装配
 * （{@code TenantDataSourceWiring} → Hikari → {@code TenantAwareDataSource}），
 * 启动期即执行 ragagent_app 的 NOSUPERUSER/NOBYPASSRLS/非表属主断言——上下文起得来
 * 本身就是一次角色校验。</p>
 */
final class PostgresTenantIsolationInfra {

    /** 测试用应用/工具角色密码（角色仅存在于一次性容器内）。 */
    static final String APP_PASSWORD = "it_app_pass";
    static final String TOOL_PASSWORD = "it_tool_pass";
    static final String OWNER_PASSWORD = "it_owner_pass";

    static final String APP_USER = "ragagent_app";
    static final String TOOL_USER = "ragagent_tool";
    static final String OWNER_USER = "ragagent_owner";
    static final String ADMIN_USER = "postgres";
    static final String ADMIN_PASSWORD = "postgres123!@#";

    private static volatile PostgreSQLContainer<?> container;

    private PostgresTenantIsolationInfra() {
    }

    /** 启动（或复用）容器并完成迁移与角色启用；幂等。 */
    static synchronized PostgreSQLContainer<?> start() {
        if (container != null) {
            return container;
        }
        PostgreSQLContainer<?> started = new PostgreSQLContainer<>(
                DockerImageName.parse("ragagent/postgres:17-pgvector-pgroonga").asCompatibleSubstituteFor("postgres"))
                .withDatabaseName("ragagent_it")
                .withUsername(ADMIN_USER)
                .withPassword(ADMIN_PASSWORD);
        started.start();
        runMigrations(started);
        enableRuntimeRoles(started);
        container = started;
        return started;
    }

    /** 完整迁移：生产由管理员账号（DB_OWNER_USER）执行，测试同口径。 */
    private static void runMigrations(PostgreSQLContainer<?> pg) {
        Path migrationsDir = SourceRoots.repoRoot().resolve("migrations").resolve("versioned");
        Flyway.configure()
                .dataSource(pg.getJdbcUrl(), ADMIN_USER, ADMIN_PASSWORD)
                .locations("filesystem:" + migrationsDir.toAbsolutePath())
                .load()
                .migrate();
    }

    /** V12 只创建 NOLOGIN 角色；部署脚本负责启用 LOGIN + 密码，测试做同样的事。 */
    private static void enableRuntimeRoles(PostgreSQLContainer<?> pg) {
        try (var connection = adminConnection(pg);
             var st = connection.createStatement()) {
            st.execute("ALTER ROLE " + APP_USER + " LOGIN PASSWORD '" + APP_PASSWORD + "'");
            st.execute("ALTER ROLE " + TOOL_USER + " LOGIN PASSWORD '" + TOOL_PASSWORD + "'");
            st.execute("ALTER ROLE " + OWNER_USER + " LOGIN PASSWORD '" + OWNER_PASSWORD + "'");
        } catch (Exception e) {
            throw new IllegalStateException("启用运行时角色失败", e);
        }
    }

    /** 管理员连接（仅用于播种/迁移/角色管理——隔离断言一律走应用角色链路）。 */
    static java.sql.Connection adminConnection(PostgreSQLContainer<?> pg) throws java.sql.SQLException {
        return java.sql.DriverManager.getConnection(pg.getJdbcUrl(), ADMIN_USER, ADMIN_PASSWORD);
    }

    /** 应用运行角色（ragagent_app）JDBC URL——供 Spring 数据源装配。 */
    static String appJdbcUrl(PostgreSQLContainer<?> pg) {
        return pg.getJdbcUrl();
    }
}
