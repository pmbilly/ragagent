package com.ragagent.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditOutcome;
import com.ragagent.audit.domain.AuditLog;
import com.ragagent.audit.repository.AuditLogRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 审计保留期清扫在 TenantLine=auto 下的系统通道语义。
 *
 * <p>清扫运行在无 {@code TenantContext} 的后台线程；若不进入 system 作用域，
 * TenantLine 会把 DELETE 注入当前租户（或直接因缺少上下文抛错），
 * 导致保留期只清一个租户/整次清扫失败。</p>
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
@AutoConfigureMockMvc
class AuditLogRetentionTenantLineTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AuditLogRepository repo;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    private AuditLog oldRow(long tenantId, int daysAgo) {
        AuditLog e = new AuditLog();
        e.setTenantId(tenantId);
        e.setAction(AuditAction.MEMBER_ADDED);
        e.setOutcome(AuditOutcome.SUCCESS);
        e.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC).minus(Duration.ofDays(daysAgo)));
        return e;
    }

    @Test
    void purgeDeletesAcrossTenantsWithoutTenantContext() {
        repo.create(oldRow(7, 100));
        repo.create(oldRow(8, 91));
        repo.create(oldRow(7, 1));

        long deleted = repo.deleteOlderThan(
                OffsetDateTime.now(ZoneOffset.UTC).minus(Duration.ofDays(90)));

        assertThat(deleted).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class))
                .isEqualTo(1);
    }
}
