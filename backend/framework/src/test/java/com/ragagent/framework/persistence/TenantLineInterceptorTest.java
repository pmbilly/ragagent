package com.ragagent.framework.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.core.exceptions.MybatisPlusException;
import com.ragagent.framework.tenant.TenantContext;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.ibatis.cursor.Cursor;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** TenantLine 渲染矩阵：SELECT/JOIN/UNION/CTE/COUNT/INSERT/UPDATE/DELETE/共享目录/system/缺上下文。 */
class TenantLineInterceptorTest {

    private static final String MODEL_LIST = "com.ragagent.model.mapper.ModelMapper.selectList";
    private static final String MODEL_BY_ID = "com.ragagent.model.mapper.ModelMapper.selectById";

    private final TenantLineInterceptor interceptor = new TenantLineInterceptor(
            new TenantLineSqlHandler(Set.of(MODEL_LIST)));

    @AfterEach
    void cleanup() {
        TenantContext.clear();
        TenantDatabaseScope.restore(null);
    }

    private static MappedStatement ms(String id, SqlCommandType type) {
        Configuration cfg = new Configuration();
        return new MappedStatement.Builder(cfg, id,
                new org.apache.ibatis.builder.StaticSqlSource(cfg, "SELECT 1"), type).build();
    }

    private String query(String id, String sql) {
        BoundSql boundSql = new BoundSql(new Configuration(), sql, List.of(), null);
        interceptor.beforeQuery(null, ms(id, SqlCommandType.SELECT), Map.of(),
                RowBounds.DEFAULT, null, boundSql);
        return boundSql.getSql();
    }

    private String write(SqlCommandType type, String sql) {
        BoundSql boundSql = new BoundSql(new Configuration(), sql, List.of(), null);
        interceptor.beforePrepare(stubHandler(ms("probe.write", type), boundSql), null, null);
        return boundSql.getSql();
    }

    @Test
    @DisplayName("普通 SELECT / COUNT：补 tenant_id = 当前租户")
    void plainAndCount() {
        TenantContext.set(42L, null, null, false, null, false);

        assertThat(query("probe.select", "SELECT id FROM chunks WHERE deleted_at IS NULL"))
                .contains("tenant_id = 42");
        assertThat(query("probe.count", "SELECT COUNT(*) FROM chunks"))
                .contains("tenant_id = 42");
    }

    @Test
    @DisplayName("JOIN：主表与次表各自带别名条件")
    void joinBothTables() {
        TenantContext.set(42L, null, null, false, null, false);

        String sql = query("probe.join",
                "SELECT c.id FROM chunks c JOIN knowledges k ON k.id = c.knowledge_id");

        assertThat(sql).contains("c.tenant_id = 42").contains("k.tenant_id = 42");
    }

    @Test
    @DisplayName("UNION 与 CTE：每个分支都被处理")
    void unionAndCte() {
        TenantContext.set(42L, null, null, false, null, false);

        String union = query("probe.union",
                "SELECT id FROM chunks UNION SELECT id FROM knowledges");
        assertThat(union.split("tenant_id = 42", -1)).hasSize(3);

        String cte = query("probe.cte",
                "WITH t AS (SELECT id FROM chunks) SELECT * FROM t");
        assertThat(cte).contains("tenant_id = 42");
    }

    @Test
    @DisplayName("INSERT：缺列时补 tenant_id；已显式写 tenant_id 时不重复加列")
    void insertColumn() {
        TenantContext.set(42L, null, null, false, null, false);

        String plain = write(SqlCommandType.INSERT,
                "INSERT INTO chunks (id, content) VALUES ('c1', 'x')");
        assertThat(plain).contains("tenant_id").contains("42");

        String explicit = write(SqlCommandType.INSERT,
                "INSERT INTO chunks (id, content, tenant_id) VALUES ('c1', 'x', 42)");
        assertThat(explicit.split("tenant_id", -1)).hasSize(2);
    }

    @Test
    @DisplayName("UPDATE / DELETE：补租户谓词")
    void updateAndDelete() {
        TenantContext.set(42L, null, null, false, null, false);

        assertThat(write(SqlCommandType.UPDATE, "UPDATE chunks SET content = 'x' WHERE id = 'c1'"))
                .contains("tenant_id = 42");
        assertThat(write(SqlCommandType.DELETE, "DELETE FROM chunks WHERE id = 'c1'"))
                .contains("tenant_id = 42");
    }

    @Test
    @DisplayName("D 类全局表与 tenants 不注入")
    void globalTablesIgnored() {
        TenantContext.set(42L, null, null, false, null, false);

        assertThat(query("probe.users", "SELECT id FROM users")).doesNotContain("tenant_id");
        assertThat(query("probe.tenants", "SELECT id FROM tenants")).doesNotContain("tenant_id");
    }

    @Test
    @DisplayName("共享目录：登记语句跳过等值注入，未登记语句照常注入")
    void sharedCatalogStatements() {
        TenantContext.set(42L, null, null, false, null, false);

        assertThat(query(MODEL_LIST, "SELECT id FROM models WHERE is_builtin = TRUE"))
                .doesNotContain("tenant_id");
        assertThat(query(MODEL_BY_ID, "SELECT id FROM models WHERE id = 'm1'"))
                .contains("tenant_id = 42");
    }

    @Test
    @DisplayName("system 作用域：读写都不改写")
    void systemScopeSkips() {
        TenantContext.set(42L, null, null, false, null, false);

        TenantSystemScope.run("渲染用例", () -> {
            assertThat(query("probe.select", "SELECT id FROM chunks")).doesNotContain("tenant_id");
            assertThat(write(SqlCommandType.INSERT, "INSERT INTO chunks (id) VALUES ('c1')"))
                    .doesNotContain("tenant_id");
        });
    }

    @Test
    @DisplayName("缺租户上下文：直接抛错，不返回 0/null")
    void missingContextFails() {
        assertThatThrownBy(() -> query("probe.select", "SELECT id FROM chunks"))
                .isInstanceOf(MybatisPlusException.class)
                .hasMessageContaining("缺少租户上下文");
        assertThatThrownBy(() -> write(SqlCommandType.DELETE, "DELETE FROM chunks WHERE id = 'c1'"))
                .isInstanceOf(MybatisPlusException.class);
    }

    @Test
    @DisplayName("解析失败：响亮失败，不 fail-open")
    void parseFailureIsLoud() {
        TenantContext.set(42L, null, null, false, null, false);

        assertThatThrownBy(() -> query("probe.pg",
                "SELECT id FROM chunks WHERE metadata #- '{a}' IS NOT NULL"))
                .isInstanceOf(MybatisPlusException.class);
    }

    /** MP 的 beforePrepare 通过 {@code delegate.mappedStatement} / {@code delegate.boundSql} 读取。 */
    private static StatementHandler stubHandler(MappedStatement ms, BoundSql boundSql) {
        return new StubHandler(new Delegate(ms, boundSql));
    }

    /** RoutingStatementHandler 的形状：delegate 暴露 mappedStatement / boundSql。 */
    private record Delegate(MappedStatement mappedStatement, BoundSql boundSql) {
        public MappedStatement getMappedStatement() {
            return mappedStatement;
        }

        public BoundSql getBoundSql() {
            return boundSql;
        }
    }

    private static final class StubHandler implements StatementHandler {

        private final Delegate delegate;

        private StubHandler(Delegate delegate) {
            this.delegate = delegate;
        }

        public Delegate getDelegate() {
            return delegate;
        }

        @Override
        public Statement prepare(Connection connection, Integer transactionTimeout) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void parameterize(Statement statement) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void batch(Statement statement) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int update(Statement statement) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <E> List<E> query(Statement statement, ResultHandler resultHandler) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <E> Cursor<E> queryCursor(Statement statement) throws SQLException {
            throw new UnsupportedOperationException();
        }

        @Override
        public BoundSql getBoundSql() {
            return delegate.getBoundSql();
        }

        @Override
        public org.apache.ibatis.executor.parameter.ParameterHandler getParameterHandler() {
            throw new UnsupportedOperationException();
        }
    }
}
