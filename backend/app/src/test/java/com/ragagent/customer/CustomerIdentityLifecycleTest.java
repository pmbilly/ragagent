package com.ragagent.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.TestSchema;
import com.ragagent.customer.api.CustomerAccountPort;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.migration.PassportIdentityMigrator;
import com.ragagent.customer.repository.CustomerRepository;
import com.ragagent.customer.repository.PassportIdentifierRepository;
import com.ragagent.customer.repository.PassportRepository;
import com.ragagent.customer.service.CustomerAccountService;
import com.ragagent.customer.service.CustomerLifecycleService;
import com.ragagent.customer.service.PassportAdminService;
import com.ragagent.customer.service.PassportIdentityCodec;
import com.ragagent.framework.security.CryptoService;
import com.ragagent.framework.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 全局护照身份与两级注销的落库语义（H2）：
 * 标识子表写入、手机号合并、legacy 双读回填、护照停用生效、租户级/平台级留痕。
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
@AutoConfigureMockMvc
class CustomerIdentityLifecycleTest {

    private static final long TENANT_A = 10003L;
    private static final long TENANT_B = 10004L;
    private static final String AES_KEY = "0123456789abcdef0123456789abcdef";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CustomerAccountService accounts;
    @Autowired
    private CustomerLifecycleService lifecycle;
    @Autowired
    private PassportAdminService passportAdmin;
    @Autowired
    private CustomerRepository customerRepository;
    @Autowired
    private PassportRepository passportRepository;
    @Autowired
    private PassportIdentifierRepository identifierRepository;
    @Autowired
    private PassportIdentityCodec codec;

    private String previousAesKey;

    @BeforeEach
    void setUp() {
        previousAesKey = CryptoService.rawAesKey();
        CryptoService.installAesKey(AES_KEY);
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        asTenant(TENANT_A);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        CryptoService.installAesKey(previousAesKey);
    }

    private static void asTenant(long tenantId) {
        TenantContext.set(tenantId, TenantContext.webUserPrincipal("1"), "admin", false, "1", false);
    }

    private long ensure(long tenantId, String issuer, String subject, String phone, String email) {
        asTenant(tenantId);
        return accounts.ensure(tenantId, new CustomerAccountPort.HostIdentity(
                issuer, subject, "Alice", "", "86", phone, email));
    }

    private long passportIdOf(long customerId) {
        return jdbc.queryForObject("SELECT passport_id FROM customers WHERE id = ?", Long.class, customerId);
    }

    private int identifierCount(long passportId, String kind) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM passport_identifiers WHERE passport_id = ? AND kind = ? "
                        + "AND deleted_at IS NULL", Integer.class, passportId, kind);
        return count == null ? 0 : count;
    }

    @Test
    void firstLoginCreatesPassportIdentifierAndCustomer() {
        long customerId = ensure(TENANT_A, "", "u-1", null, null);
        long passportId = passportIdOf(customerId);

        assertThat(identifierCount(passportId, "host_sso")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT issuer FROM passports WHERE id = ?", String.class, passportId))
                .isEqualTo("tenant:" + TENANT_A);
        assertThat(jdbc.queryForObject("SELECT identifier_enc FROM passport_identifiers "
                        + "WHERE passport_id = ? AND kind = 'host_sso'", String.class, passportId))
                .startsWith(PassportIdentityCodec.PID_ENC_PREFIX);

        assertThat(ensure(TENANT_A, "", "u-1", null, null)).isEqualTo(customerId);
    }

    @Test
    void phoneMatchLinksHostSubjectWithoutMovingData() {
        long first = ensure(TENANT_A, "", "u-a", "138 0013-8000", null);
        long passportId = passportIdOf(first);

        long second = ensure(TENANT_A, "", "u-b", "13800138000", null);

        assertThat(second).isEqualTo(first);
        assertThat(identifierCount(passportId, "host_sso")).isEqualTo(2);
        assertThat(identifierCount(passportId, "phone")).isEqualTo(1);
    }

    @Test
    void emailBecomesAttachedIdentifierOnCreation() {
        long customerId = ensure(TENANT_A, "", "u-mail", null, " Alice@Example.com ");
        long passportId = passportIdOf(customerId);
        assertThat(identifierCount(passportId, "email")).isEqualTo(1);
    }

    @Test
    void legacyIdentifierIsAdoptedAndBackfilled() {
        jdbc.update("INSERT INTO passports (id, kind, identifier, status, issuer, created_at, updated_at) "
                        + "VALUES (?, 'host_sso', ?, 'active', '', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                9001L, TENANT_A + ":legacy-u");

        long customerId = ensure(TENANT_A, "", "legacy-u", null, null);

        assertThat(passportIdOf(customerId)).isEqualTo(9001L);
        assertThat(identifierCount(9001L, "host_sso")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT issuer FROM passports WHERE id = 9001", String.class))
                .isEqualTo("tenant:" + TENANT_A);
    }

    @Test
    void disabledPassportBlocksLoginAndProfile() {
        long customerId = ensure(TENANT_A, "", "u-risk", null, null);
        long passportId = passportIdOf(customerId);

        PassportAdminService.PassportView view =
                passportAdmin.setStatus(passportId, "disabled", "manual review");
        assertThat(view.status()).isEqualTo("disabled");
        assertThat(accounts.isActive(TENANT_A, customerId)).isFalse();
        assertThat(accounts.findProfile(TENANT_A, customerId)).isNull();
        assertThatThrownBy(() -> ensure(TENANT_A, "", "u-risk", null, null))
                .isInstanceOf(CustomerAccountPort.CustomerDisabledException.class);
    }

    @Test
    void tenantDeletionWritesComplianceRecord() {
        long customerId = ensure(TENANT_A, "", "u-del", null, null);
        Customer customer = customerRepository.findActiveById(TENANT_A, customerId);
        assertThat(customer).isNotNull();

        lifecycle.deleteCustomer(customer);

        assertThat(customerRepository.findActiveById(TENANT_A, customerId)).isNull();
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT level, tenant_id, passport_id, customer_id, identifier_hash "
                        + "FROM customer_deletions WHERE customer_id = ?", customerId);
        assertThat(row.get("level")).isEqualTo("tenant");
        assertThat(((Number) row.get("tenant_id")).longValue()).isEqualTo(TENANT_A);
        assertThat(((Number) row.get("customer_id")).longValue()).isEqualTo(customerId);
        assertThat((String) row.get("identifier_hash")).hasSize(64);
    }

    @Test
    void platformDeletionSpansTenantsAndRecordsOnce() {
        long customerA = ensure(TENANT_A, "host-x", "u-x", null, null);
        long customerB = ensure(TENANT_B, "host-x", "u-x", null, null);
        long passportId = passportIdOf(customerA);
        assertThat(passportIdOf(customerB)).isEqualTo(passportId);

        asTenant(TENANT_A);
        CustomerLifecycleService.DeleteOutcome outcome =
                lifecycle.deletePassport("host-x", passportId, "tester", "user request", null);

        assertThat(outcome.customersDeleted()).isEqualTo(2);
        asTenant(TENANT_A);
        assertThat(customerRepository.findActiveById(TENANT_A, customerA)).isNull();
        asTenant(TENANT_B);
        assertThat(customerRepository.findActiveById(TENANT_B, customerB)).isNull();
        assertThat(identifierRepository.listActiveByPassport(passportId)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM passports WHERE id = ?", Object.class, passportId))
                .isNotNull();

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT level, tenant_id FROM customer_deletions WHERE passport_id = ?", passportId);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("level")).isEqualTo("platform");
        assertThat(((Number) rows.get(0).get("tenant_id")).longValue()).isZero();
    }

    @Test
    void repeatedHostDeletionIsIdempotent() {
        ensure(TENANT_A, "host-x", "u-idem", null, null);

        var first = passportAdmin.deleteByIdentifier("host-x", "host_sso", "", "u-idem", "request");
        var second = passportAdmin.deleteByIdentifier("host-x", "host_sso", "", "u-idem", "request");

        assertThat(first.alreadyDeleted()).isFalse();
        assertThat(second.alreadyDeleted()).isTrue();
        assertThat(second.memoriesErased()).isZero();
    }

    @Test
    void migratorBackfillsLegacyRowsAndStopsOnUnparsedForm() {
        jdbc.update("INSERT INTO passports (id, kind, identifier, status, issuer, created_at, updated_at) "
                        + "VALUES (?, 'host_sso', ?, 'active', '', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                9101L, TENANT_A + ":m-1");
        jdbc.update("INSERT INTO passports (id, kind, identifier, status, issuer, created_at, updated_at) "
                        + "VALUES (?, 'host_sso', ?, 'active', '', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                9102L, "bad-format");
        PassportIdentityMigrator migrator = new PassportIdentityMigrator(passportRepository,
                identifierRepository, codec, true);

        migrator.run(null);

        assertThat(jdbc.queryForObject("SELECT issuer FROM passports WHERE id = 9101", String.class))
                .isEqualTo("tenant:" + TENANT_A);
        assertThat(identifierCount(9101L, "host_sso")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT issuer FROM passports WHERE id = 9102", String.class))
                .isEmpty();

        migrator.run(null);
        assertThat(identifierCount(9101L, "host_sso")).isEqualTo(1);
    }
}
