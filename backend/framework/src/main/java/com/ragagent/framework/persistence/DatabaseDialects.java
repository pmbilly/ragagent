package com.ragagent.framework.persistence;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 数据库方言判定。
 *
 * <p>不少仓储在 SQL 里对 PostgreSQL 与其它库走不同分支（如 {@code ->>} JSON 取值、
 * {@code ON CONFLICT}、位运算写法）。此前每个类各自写一遍"连一次库、取
 * {@code DatabaseMetaData.getDatabaseProductName()}、判断是否 postgres"的探测逻辑，
 * 全仓重复了十几处。本类把它收敛成一处：判定时机与语义不变（构造期探测一次），
 * 读代码时也不用再逐个实现去确认"它到底怎么判的"。</p>
 */
public final class DatabaseDialects {

    private static final Logger log = LoggerFactory.getLogger(DatabaseDialects.class);

    /** 数据库族：PG / H2 / 其它（SQL 分支只在这三档上分叉）。 */
    public enum Kind {
        POSTGRES,
        H2,
        OTHER
    }

    private DatabaseDialects() {
    }

    /** 当前数据源族。探测失败按 {@link Kind#OTHER}（与既有非 PG 分支同语义）。 */
    public static Kind kind(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            String lower = product == null ? "" : product.toLowerCase(Locale.ROOT);
            if (lower.contains("postgres")) {
                return Kind.POSTGRES;
            }
            if (lower.contains("h2")) {
                return Kind.H2;
            }
            return Kind.OTHER;
        } catch (SQLException e) {
            log.warn("database product detection failed, assuming other", e);
            return Kind.OTHER;
        }
    }

    /**
     * 当前数据源是否 PostgreSQL。
     *
     * @return 探测失败（连不上 / 元数据异常）时返回 {@code false}——与非 PG 分支同语义
     */
    public static boolean isPostgres(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("postgres");
        } catch (SQLException e) {
            // 失败按非 PG 分支走是既有语义；这里集中告警一次，替代此前各副本散落的日志
            log.warn("database product detection failed, assuming non-postgres", e);
            return false;
        }
    }

    /** 同 {@link #isPostgres(DataSource)}，便于已持有 {@link JdbcTemplate} 的调用方直接使用。 */
    public static boolean isPostgres(JdbcTemplate jdbcTemplate) {
        return isPostgres(jdbcTemplate.getDataSource());
    }
}
