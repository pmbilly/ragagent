package com.ragagent.config;

import com.ragagent.framework.persistence.TenantAwareDataSource;
import com.ragagent.framework.persistence.TenantDatabaseBinding;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 租户感知 DataSource 装配：PostgreSQL 用 {@link TenantAwareDataSource} 包一层
 * （借出绑定 {@code app.tenant_id}、归还清理），H2/其它库显式 no-op。
 *
 * <p>{@code ragagent.persistence.tenant-binding=off} 可整体关闭绑定（排障用；
 * 关闭后 RLS 批次不会回退到属主连接的安全网，仅限本地）。</p>
 *
 * <p>启动断言：运行时账号名为 {@code ragagent_app}/{@code ragagent_tool} 时，
 * 必须是 NOSUPERUSER、NOBYPASSRLS 且不是 public 表属主；其它账号（本地 postgres）
 * 只告警——超级用户连接上 RLS 不构成兜底。</p>
 */
@Configuration
public class TenantDataSourceWiring {

    private static final Logger log = LoggerFactory.getLogger(TenantDataSourceWiring.class);

    @Bean(destroyMethod = "close")
    @Primary
    public DataSource dataSource(DataSourceProperties properties,
                                 @Value("${ragagent.persistence.tenant-binding:auto}") String mode) {
        DataSource target = properties.initializeDataSourceBuilder().build();
        if (!"auto".equalsIgnoreCase(mode) || !isPostgres(properties)) {
            return target;
        }
        assertRuntimeRole(target, properties.getUsername());
        TenantAwareDataSource aware = new TenantAwareDataSource(target);
        TenantDatabaseBinding.register(aware);
        return aware;
    }

    /**
     * 可选：受控 SQL（DatabaseQueryTool）专用只读账号。配置齐全才建，缺失时回落主 DataSource。
     *
     * <p>独立池 + {@code readOnly=true}：工具 SQL 不与应用写连接共用权限；
     * 仍包 {@link TenantAwareDataSource}，借出时绑定 {@code app.tenant_id} 供 RLS 兜底。</p>
     */
    @Bean(name = "ragagentToolDataSource", destroyMethod = "close")
    @ConditionalOnProperty(prefix = "ragagent.tools.db", name = "enabled", havingValue = "true")
    public DataSource ragagentToolDataSource(
            @Value("${ragagent.tools.db.url:}") String url,
            @Value("${ragagent.tools.db.username:}") String username,
            @Value("${ragagent.tools.db.password:}") String password) {
        if (url.isBlank() || username.isBlank()) {
            throw new IllegalStateException(
                    "ragagent.tools.db 已启用但 url/username 未配置");
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setReadOnly(true);
        config.setMaximumPoolSize(2);
        config.setMinimumIdle(0);
        config.setPoolName("ragagent-tool");
        HikariDataSource target = new HikariDataSource(config);
        assertRuntimeRole(target, username);
        return new TenantAwareDataSource(target);
    }

    /** 工具 SQL 专用模板；未配置时不创建，调用方回落到主模板。 */
    @Bean(name = "ragagentToolJdbc")
    @ConditionalOnBean(name = "ragagentToolDataSource")
    public JdbcTemplate ragagentToolJdbc(
            @Qualifier("ragagentToolDataSource") DataSource toolDataSource) {
        return new JdbcTemplate(toolDataSource);
    }

    private static boolean isPostgres(DataSourceProperties properties) {
        String url = properties.getUrl();
        if (url != null && url.startsWith("jdbc:postgresql:")) {
            return true;
        }
        String driver = properties.getDriverClassName();
        return driver != null && driver.contains("postgresql");
    }

    private static void assertRuntimeRole(DataSource target, String username) {
        boolean enforced = username != null
                && (username.startsWith("ragagent_app") || username.startsWith("ragagent_tool"));
        try (Connection connection = target.getConnection()) {
            boolean privileged;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user");
                 ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return;
                }
                privileged = rs.getBoolean(1) || rs.getBoolean(2);
            }
            boolean ownsTables;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT count(*) FROM pg_class c JOIN pg_roles r ON r.oid = c.relowner"
                            + " WHERE r.rolname = current_user AND c.relnamespace = 'public'::regnamespace"
                            + " AND c.relkind IN ('r', 'p') AND c.relname <> 'flyway_schema_history'");
                 ResultSet rs = ps.executeQuery()) {
                ownsTables = rs.next() && rs.getLong(1) > 0;
            }
            if (enforced && (privileged || ownsTables)) {
                throw new IllegalStateException("运行时角色 " + username
                        + " 具备 SUPERUSER/BYPASSRLS 或是表属主，行级安全不会生效");
            }
            if (!enforced && privileged) {
                log.warn("[TenantDataSourceWiring] 运行时账号 {} 是超级用户/绕过 RLS，"
                        + "行级安全不构成兜底（仅限本地/排障）", username);
            }
        } catch (SQLException e) {
            if (enforced) {
                throw new IllegalStateException("无法校验运行时角色属性：" + username, e);
            }
            log.warn("[TenantDataSourceWiring] 运行时角色校验跳过", e);
        }
    }
}
