package com.ragagent.customer;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.TestSchema;
import com.ragagent.customer.domain.Customer;
import com.ragagent.customer.repository.CustomerRepository;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** 客户仓储在 H2 上的写入语义：档案更新只改展示名，状态更新不碰档案列。 */
@SpringBootTest
@AutoConfigureMockMvc
class CustomerRepositoryTest {

    private static final long TENANT = 10003L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CustomerRepository repo;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    private Customer insertCustomer() {
        Customer c = new Customer();
        c.setId(IdWorker.getId());
        c.setTenantId(TENANT);
        c.setPassportId(IdWorker.getId());
        c.setDisplayName("old");
        c.setStatus(Customer.STATUS_ACTIVE);
        repo.insert(c);
        return c;
    }

    @Test
    void updateProfileUpdatesDisplayName() {
        Customer c = insertCustomer();

        int changed = repo.updateProfile(TENANT, c.getId(), "new", OffsetDateTime.now());

        assertThat(changed).isEqualTo(1);
        Customer after = repo.findActiveById(TENANT, c.getId());
        assertThat(after.getDisplayName()).isEqualTo("new");
    }

    @Test
    void updateStatusOnlyTouchesStatus() {
        Customer c = insertCustomer();

        int changed = repo.updateStatus(TENANT, c.getId(), Customer.STATUS_DISABLED, OffsetDateTime.now());

        assertThat(changed).isEqualTo(1);
        Customer after = repo.findActiveById(TENANT, c.getId());
        assertThat(after.getStatus()).isEqualTo(Customer.STATUS_DISABLED);
        assertThat(after.getDisplayName()).isEqualTo("old");
    }
}
