package com.ragagent.customer;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.TestSchema;
import com.ragagent.customer.api.ImBindingPort;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.repository.CustomerRepository;
import com.ragagent.customer.service.CustomerAdminService;
import com.ragagent.customer.service.ImBindingService;
import com.ragagent.framework.tenant.TenantContext;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * IM 绑定码：签发/消费/过期/跨租户不可见/解绑。
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
class ImBindingServiceTest {

    private static final long TENANT_A = 20001L;
    private static final long TENANT_B = 20002L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ImBindingService service;
    @Autowired
    private CustomerRepository customerRepository;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        asTenant(TENANT_A);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static void asTenant(long tenantId) {
        TenantContext.set(tenantId, TenantContext.webUserPrincipal("1"), "admin", false, "1", false);
    }

    private long seedCustomer(long tenantId) {
        asTenant(tenantId);
        Customer customer = new Customer();
        customer.setId(IdWorker.getId());
        customer.setTenantId(tenantId);
        customer.setPassportId(IdWorker.getId());
        customer.setDisplayName("Alice");
        customer.setStatus(Customer.STATUS_ACTIVE);
        customerRepository.insert(customer);
        return customer.getId();
    }

    @Test
    void issuedCodeBindsAndIsSingleUse() {
        long customerId = seedCustomer(TENANT_A);

        ImBindingPort.IssuedCode issued = service.issueCode(TENANT_A, customerId);
        assertThat(issued.code()).matches("\\d{6}");

        ImBindingPort.BindResult result = service.bind(TENANT_A, "slack", "U-1", issued.code());
        assertThat(result.ok()).isTrue();
        assertThat(service.resolveCustomerId(TENANT_A, "slack", "U-1"))
                .isEqualTo(String.valueOf(customerId));

        assertThat(service.bind(TENANT_A, "wecom", "U-2", issued.code()).status())
                .isEqualTo(ImBindingPort.BindResult.USED);
    }

    @Test
    void expiredCodeIsRejected() {
        long customerId = seedCustomer(TENANT_A);
        ImBindingPort.IssuedCode issued = service.issueCode(TENANT_A, customerId);
        jdbc.update("UPDATE im_binding_codes SET expires_at = ?", OffsetDateTime.now().minusMinutes(1));

        assertThat(service.bind(TENANT_A, "slack", "U-1", issued.code()).status())
                .isEqualTo(ImBindingPort.BindResult.EXPIRED);
    }

    @Test
    void codeIsInvisibleToAnotherTenant() {
        long customerId = seedCustomer(TENANT_A);
        ImBindingPort.IssuedCode issued = service.issueCode(TENANT_A, customerId);

        asTenant(TENANT_B);

        assertThat(service.bind(TENANT_B, "slack", "U-1", issued.code()).status())
                .isEqualTo(ImBindingPort.BindResult.NOT_FOUND);
    }

    @Test
    void unbindRemovesResolution() {
        long customerId = seedCustomer(TENANT_A);
        ImBindingPort.IssuedCode issued = service.issueCode(TENANT_A, customerId);
        assertThat(service.bind(TENANT_A, "slack", "U-1", issued.code()).ok()).isTrue();

        service.unbind(TENANT_A, customerId, "slack", "U-1");

        assertThat(service.resolveCustomerId(TENANT_A, "slack", "U-1")).isEmpty();
    }

    @Test
    void issuingAgainInvalidatesPreviousCode() {
        long customerId = seedCustomer(TENANT_A);
        ImBindingPort.IssuedCode first = service.issueCode(TENANT_A, customerId);
        service.issueCode(TENANT_A, customerId);

        assertThat(service.bind(TENANT_A, "slack", "U-1", first.code()).status())
                .isEqualTo(ImBindingPort.BindResult.USED);
    }

    @Test
    void unknownCustomerIsRejected() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> service.issueCode(TENANT_A, 999999L))
                .isInstanceOf(CustomerAdminService.CustomerNotFoundException.class);
    }
}
