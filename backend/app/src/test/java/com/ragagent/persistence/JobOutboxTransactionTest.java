package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.TestSchema;
import com.ragagent.framework.task.JobOutboxWriter;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** outbox 与业务写必须同事务：H2 + DataSourceTransactionManager 的回滚/提交证明。 */
class JobOutboxTransactionTest {

    private static final long TENANT = 910003L;

    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private JobOutboxWriter writer;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:joboutbox-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        TestSchema.createTables(jdbc);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        writer = new JobOutboxWriter(jdbc);
    }

    @Test
    @DisplayName("业务回滚时 outbox 行一并回滚（同一 Spring 事务）")
    void rollbackLeavesNeitherRow() {
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            insertBusinessRow();
            writer.append(TENANT, "probe", "{\"n\":1}", "probe-rollback");
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(count("tenants")).isZero();
        assertThat(count("job_outbox")).isZero();
    }

    @Test
    @DisplayName("业务提交时 outbox 行一并提交且状态为 pending")
    void commitLeavesBothRows() {
        tx.executeWithoutResult(status -> {
            insertBusinessRow();
            writer.append(TENANT, "probe", "{\"n\":1}", "probe-commit");
        });

        assertThat(count("tenants")).isEqualTo(1);
        assertThat(count("job_outbox")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM job_outbox", String.class))
                .isEqualTo("pending");
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM job_outbox", Long.class))
                .isEqualTo(TENANT);
    }

    @Test
    @DisplayName("非法 tenant/payload 在写库前拒绝")
    void rejectsInvalidInput() {
        assertThatThrownBy(() -> writer.append(0L, "probe", "{}", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> writer.append(TENANT, " ", "{}", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> writer.append(TENANT, "probe", "", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void insertBusinessRow() {
        jdbc.update("INSERT INTO tenants (name, business) VALUES ('outbox-probe', 'test')");
    }

    private int count(String table) {
        Integer value = jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return value == null ? 0 : value;
    }
}
