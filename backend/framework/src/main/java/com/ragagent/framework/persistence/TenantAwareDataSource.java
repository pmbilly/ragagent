package com.ragagent.framework.persistence;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 在借出的连接上绑定 {@code app.tenant_id}，归还前清理；清理失败即关闭物理连接。
 *
 * <p><b>只用于 PostgreSQL</b>：绑定语句是 {@code set_config}。H2 等测试库由装配层
 * 直接返回原始 DataSource（显式 no-op），本类不做方言探测。</p>
 *
 * <p>绑定时机：</p>
 * <ol>
 * <li>借出时——按当前 {@link TenantDatabaseScope} 写入；{@code autoCommit=false}
 * 用事务内 {@code set_config(..., true)}，自动提交用会话级 {@code set_config(..., false)}。</li>
 * <li>系统作用域进出时——{@link #rebindCurrentTransaction()} 在已绑定的事务连接上重写，
 * 避免“事务先借连接、随后才进系统通道”时作用域丢失。</li>
 * </ol>
 *
 * <p>归还时先清空（会话级），再回读校验；清理抛错或值不符就 {@code abort} 物理连接，
 * 不把可疑连接还给池。</p>
 */
public final class TenantAwareDataSource extends DelegatingDataSource implements TenantDatabaseBinder {

    private static final Logger log = LoggerFactory.getLogger(TenantAwareDataSource.class);

    private static final String SETTING = "app.tenant_id";
    private static final String SET_SQL = "SELECT set_config('" + SETTING + "', ?, ?)";
    private static final String READ_SQL =
            "SELECT current_setting('" + SETTING + "', true) AS value";

    public TenantAwareDataSource(DataSource target) {
        super(Objects.requireNonNull(target, "target"));
    }

    @Override
    public Connection getConnection() throws SQLException {
        return adopt(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return adopt(super.getConnection(username, password));
    }

    private Connection adopt(Connection physical) throws SQLException {
        try {
            bind(physical);
        } catch (SQLException | RuntimeException e) {
            closeQuietly(physical);
            throw e;
        }
        return wrap(physical);
    }

    /** 事务内重绑：无已绑定连接时静默返回（借出时自会绑定）。 */
    @Override
    public void rebindCurrentTransaction() {
        Object resource = TransactionSynchronizationManager.getResource(this);
        if (!(resource instanceof ConnectionHolder holder) || holder.getConnection() == null) {
            return;
        }
        try {
            bind(holder.getConnection());
        } catch (SQLException e) {
            throw new IllegalStateException("租户数据库作用域切换失败", e);
        }
    }

    private void bind(Connection connection) throws SQLException {
        String value = TenantDatabaseScope.settingValue();
        boolean local = !connection.getAutoCommit();
        try (PreparedStatement ps = connection.prepareStatement(SET_SQL)) {
            ps.setString(1, value);
            ps.setBoolean(2, local);
            ps.execute();
        }
    }

    private void clear(Connection connection) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(SET_SQL)) {
            ps.setString(1, "");
            ps.setBoolean(2, false);
            ps.execute();
        }
        try (PreparedStatement ps = connection.prepareStatement(READ_SQL);
             ResultSet rs = ps.executeQuery()) {
            String actual = rs.next() ? rs.getString("value") : null;
            if (actual != null && !actual.isEmpty()) {
                throw new SQLException("app.tenant_id 清理后仍为 " + actual);
            }
        }
    }

    private Connection wrap(Connection physical) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (proxy, method, args) -> {
                    if ("close".equals(method.getName())) {
                        release(physical);
                        return null;
                    }
                    if ("equals".equals(method.getName())) {
                        return proxy == args[0];
                    }
                    if ("hashCode".equals(method.getName())) {
                        return System.identityHashCode(proxy);
                    }
                    if ("toString".equals(method.getName())) {
                        return "TenantAware[" + physical + "]";
                    }
                    try {
                        return method.invoke(physical, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private void release(Connection physical) {
        boolean clean = true;
        try {
            clear(physical);
        } catch (SQLException | RuntimeException e) {
            clean = false;
            log.error("[TenantAwareDataSource] 清理租户上下文失败，关闭物理连接", e);
        }
        if (!clean) {
            try {
                physical.abort(Runnable::run);
            } catch (SQLException | RuntimeException e) {
                log.warn("[TenantAwareDataSource] abort 物理连接失败", e);
            }
        }
        closeQuietly(physical);
    }

    private static void closeQuietly(Connection connection) {
        try {
            connection.close();
        } catch (SQLException e) {
            log.warn("[TenantAwareDataSource] 关闭连接失败", e);
        }
    }

    /** 装配层关闭时同步关闭物理池（{@code @Bean(destroyMethod = "close")}）。 */
    public void close() {
        DataSource target = getTargetDataSource();
        if (target instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("[TenantAwareDataSource] 关闭底层 DataSource 失败", e);
            }
        }
    }
}
