package com.ragagent.framework.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.framework.tenant.TenantContext;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 租户感知 DataSource：借出绑定、归还清理、清理失败关闭物理连接、事务内重绑。 */
class TenantAwareDataSourceTest {

    private final FakeDb db = new FakeDb();
    private final TenantAwareDataSource dataSource = new TenantAwareDataSource(db);

    @org.junit.jupiter.api.BeforeEach
    void registerBinder() {
        TenantDatabaseBinding.register(dataSource);
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
        TenantDatabaseScope.restore(null);
        TenantDatabaseBinding.clear();
    }

    @Test
    @DisplayName("借出按租户绑定；自动提交用会话级；归还清空并回读校验")
    void bindsOnBorrowAndClearsOnClose() throws Exception {
        TenantContext.set(42L, null, null, false, null, false);

        Connection connection = dataSource.getConnection();
        assertThat(db.bindings).containsExactly("42");
        assertThat(db.locals).containsExactly(false);

        connection.close();
        assertThat(db.clears).isEqualTo(1);
        assertThat(db.clearSucceeded).isTrue();
        assertThat(db.closed).isEqualTo(1);
        assertThat(db.aborts).isZero();
    }

    @Test
    @DisplayName("事务内（autoCommit=false）用 SET LOCAL，系统作用域写 system")
    void transactionUsesLocalSetting() throws Exception {
        db.autoCommit = false;
        TenantContext.set(7L, null, null, false, null, false);

        try (Connection connection = dataSource.getConnection()) {
            assertThat(db.bindings).containsExactly("7");
            assertThat(db.locals).containsExactly(true);
        }

        TenantSystemScope.run("平台 Key", () -> {
            try (Connection connection = dataSource.getConnection()) {
                assertThat(db.bindings).contains("system");
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    @Test
    @DisplayName("清理失败：abort 物理连接，不静默归还")
    void failedCleanupAbortsConnection() throws Exception {
        TenantContext.set(42L, null, null, false, null, false);
        db.failClear = true;
        Connection connection = dataSource.getConnection();

        connection.close();

        assertThat(db.aborts).isEqualTo(1);
        assertThat(db.closed).isEqualTo(1);
    }

    @Test
    @DisplayName("系统作用域进入/退出在已绑定的事务连接上重绑")
    void rebindsBoundTransactionConnection() throws Exception {
        TenantContext.set(9L, null, null, false, null, false);
        Connection bound = db.raw();
        ConnectionHolder holder = new ConnectionHolder(bound);
        TransactionSynchronizationManager.bindResource(dataSource, holder);
        try {
            TenantSystemScope.run("重绑用例", () -> { });
        } finally {
            TransactionSynchronizationManager.unbindResource(dataSource);
        }

        assertThat(db.bindings).containsExactly("system", "9");
    }

    @Test
    @DisplayName("借出时绑定失败：关闭物理连接并抛错")
    void bindFailureClosesConnection() {
        TenantContext.set(42L, null, null, false, null, false);
        db.failBind = true;

        assertThatThrownBy(dataSource::getConnection).isInstanceOf(SQLException.class);
        assertThat(db.closed).isEqualTo(1);
    }

    /** 最小 JDBC 假实现：记录 set_config 的值与 is_local，模拟回读校验。 */
    private static final class FakeDb implements javax.sql.DataSource {

        final List<String> bindings = new ArrayList<>();
        final List<Boolean> locals = new ArrayList<>();
        int clears;
        int closed;
        int aborts;
        boolean clearSucceeded;
        boolean failClear;
        boolean failBind;
        boolean autoCommit = true;
        String value = "";
        private Connection raw;

        Connection raw() {
            if (raw == null) {
                raw = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                        new Class<?>[] {Connection.class}, (proxy, method, args) -> switch (method.getName()) {
                            case "getAutoCommit" -> autoCommit;
                            case "prepareStatement" -> statement((String) args[0]);
                            case "close" -> {
                                closed++;
                                yield null;
                            }
                            case "abort" -> {
                                aborts++;
                                yield null;
                            }
                            case "isClosed" -> false;
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            case "toString" -> "fake-connection";
                            default -> defaultValue(method.getReturnType());
                        });
            }
            return raw;
        }

        private PreparedStatement statement(String sql) {
            return (PreparedStatement) Proxy.newProxyInstance(
                    PreparedStatement.class.getClassLoader(),
                    new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "setString" -> {
                            pendingValue = (String) args[1];
                            yield null;
                        }
                        case "setBoolean" -> {
                            pendingLocal = (Boolean) args[1];
                            yield null;
                        }
                        case "execute" -> {
                            apply(pendingValue, pendingLocal);
                            yield false;
                        }
                        case "executeQuery" -> resultSet();
                        case "close" -> null;
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "fake-statement";
                        default -> defaultValue(method.getReturnType());
                    });
        }

        private void apply(String bound, boolean local) throws SQLException {
            if (bound == null) {
                return;
            }
            if (bound.isEmpty()) {
                clears++;
                if (failClear) {
                    throw new SQLException("clear failed");
                }
                value = "";
                clearSucceeded = true;
                return;
            }
            if (failBind && bound.equals("42")) {
                throw new SQLException("bind failed");
            }
            bindings.add(bound);
            locals.add(local);
            value = bound;
        }

        private ResultSet resultSet() {
            boolean[] first = {true};
            return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                    new Class<?>[] {ResultSet.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "next" -> {
                            boolean next = first[0];
                            first[0] = false;
                            yield next;
                        }
                        case "getString" -> value;
                        case "close" -> null;
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "fake-result-set";
                        default -> defaultValue(method.getReturnType());
                    });
        }

        private String pendingValue;
        private boolean pendingLocal;

        private static Object defaultValue(Class<?> type) {
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class || type == long.class || type == short.class) {
                return 0;
            }
            return null;
        }

        @Override
        public Connection getConnection() {
            return raw();
        }

        @Override
        public Connection getConnection(String username, String password) {
            return raw();
        }

        @Override
        public java.io.PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(java.io.PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public java.util.logging.Logger getParentLogger() {
            return null;
        }

        @Override
        public <T> T unwrap(Class<T> iface) {
            return null;
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}
