package com.ragagent.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.TestSchema;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.repository.CustomerRepository;
import com.ragagent.framework.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Task 3：Customer XML 已删除手写 tenant_id，必须由 TenantLine 注入。
 *
 * <p>关键断言：显式传 B 租户 id、当前上下文 A → 读不到 B 的行。只有注入生效才为空。</p>
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
class CustomerXmlTenantLineTest {

    private static final long TENANT_A = 20101L;
    private static final long TENANT_B = 20102L;
    private static final long CUSTOMER_A = 910001L;
    private static final long CUSTOMER_B = 910002L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CustomerRepository repository;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        seed(TENANT_A, CUSTOMER_A, "A");
        seed(TENANT_B, CUSTOMER_B, "B");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("显式 B + 上下文 A：仍只返回 A 的行；上下文 B 才返回 B")
    void injectedTenantWinsOverExplicitParameter() {
        asTenant(TENANT_A);
        assertThat(repository.findActiveById(TENANT_B, CUSTOMER_B)).isNull();
        assertThat(repository.listPaged(TENANT_B, null, 10, 0))
                .extracting(Customer::getId).containsExactly(CUSTOMER_A);
        assertThat(repository.countPaged(TENANT_B, null)).isEqualTo(1);
        assertThat(repository.findActiveById(TENANT_A, CUSTOMER_A)).isNotNull();

        asTenant(TENANT_B);
        assertThat(repository.findActiveById(TENANT_A, CUSTOMER_A)).isNull();
        assertThat(repository.findActiveById(TENANT_B, CUSTOMER_B)).isNotNull();
        assertThat(repository.listPaged(TENANT_B, null, 10, 0))
                .extracting(Customer::getId).containsExactly(CUSTOMER_B);
    }

    @Test
    @DisplayName("auto 档缺租户上下文：XML statement 直接抛错")
    void missingContextFailsClosed() {
        TenantContext.clear();
        assertThatThrownBy(() -> repository.findActiveById(TENANT_A, CUSTOMER_A))
                .isInstanceOf(org.mybatis.spring.MyBatisSystemException.class)
                .hasRootCauseInstanceOf(
                        com.baomidou.mybatisplus.core.exceptions.MybatisPlusException.class);
    }

    private void seed(long tenantId, long customerId, String name) {
        jdbc.update("""
                INSERT INTO customers (id, tenant_id, passport_id, display_name, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'active', NOW(), NOW())
                """, customerId, tenantId, IdWorker.getId(), name);
    }

    private static void asTenant(long tenantId) {
        TenantContext.set(tenantId, TenantContext.webUserPrincipal("1"), "owner", false, "1", false);
    }
}
