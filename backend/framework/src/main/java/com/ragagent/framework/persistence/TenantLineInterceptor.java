package com.ragagent.framework.persistence;

import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import java.sql.Connection;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;

/**
 * TenantLine 的受控外壳：在 MP 自带的自动注入外面加两件事——
 *
 * <ol>
 * <li><b>system 作用域跳过</b>：{@link TenantDatabaseScope#isSystem()} 时 SELECT 与
 * INSERT/UPDATE/DELETE 都不改写（系统通道自己承担跨租户语义）。</li>
 * <li><b>语句上下文</b>：把当前 MappedStatement id 放进 ThreadLocal，供
 * {@link TenantLineSqlHandler} 判断“共享目录读”是否跳过等值注入；
 * 跳过只对登记语句生效，且只影响 4 张共享目录表。</li>
 * </ol>
 *
 * <p>解析失败由 MP 抛出 {@code MybatisPlusException}（fail-loud），不做 fail-open。</p>
 */
public final class TenantLineInterceptor extends TenantLineInnerInterceptor {

    private static final ThreadLocal<String> CURRENT_STATEMENT = new ThreadLocal<>();

    public TenantLineInterceptor(TenantLineSqlHandler handler) {
        super(handler);
    }

    /** 当前正在改写的语句 id；不在改写上下文时为空串。 */
    static String currentStatementId() {
        String id = CURRENT_STATEMENT.get();
        return id == null ? "" : id;
    }

    /** raw {@code ResultHandler} 是父接口签名（参数化会因擦除相同而破坏覆盖）。 */
    @Override
    @SuppressWarnings("rawtypes")
    public void beforeQuery(Executor executor, MappedStatement ms, Object parameter,
                            RowBounds rowBounds, ResultHandler resultHandler, BoundSql boundSql) {
        CURRENT_STATEMENT.set(ms.getId());
        try {
            if (TenantDatabaseScope.isSystem()) {
                return;
            }
            super.beforeQuery(executor, ms, parameter, rowBounds, resultHandler, boundSql);
        } finally {
            CURRENT_STATEMENT.remove();
        }
    }

    /** RoutingStatementHandler 把 BaseStatementHandler（含 mappedStatement）包在 delegate 里。 */
    private static String statementId(StatementHandler sh) {
        var meta = SystemMetaObject.forObject(sh);
        Object mapped = meta.hasGetter("mappedStatement")
                ? meta.getValue("mappedStatement") : meta.getValue("delegate.mappedStatement");
        return mapped instanceof MappedStatement statement ? statement.getId() : "";
    }

    @Override
    public void beforePrepare(StatementHandler sh, Connection connection, Integer transactionTimeout) {
        if (TenantDatabaseScope.isSystem()) {
            return;
        }
        // selectOne 走 BaseMapper 的 selectWithCursor（直接 SqlSession.selectCursor），
        // 不经过 beforeQuery；共享目录白名单也必须在这里看到 statement id。
        CURRENT_STATEMENT.set(statementId(sh));
        try {
            super.beforePrepare(sh, connection, transactionTimeout);
        } finally {
            CURRENT_STATEMENT.remove();
        }
    }
}
