package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.ragagent.audit.domain.AuditLog;
import com.ragagent.audit.mapper.AuditLogMapper;
import com.ragagent.auth.domain.AuthToken;
import com.ragagent.auth.domain.TenantMember;
import com.ragagent.auth.domain.User;
import com.ragagent.auth.mapper.AuthTokenMapper;
import com.ragagent.auth.mapper.TenantMemberMapper;
import com.ragagent.auth.mapper.UserMapper;
import com.ragagent.config.MybatisPlusConfig;
import com.ragagent.config.TenantDataSourceWiring;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.TenantSystemScope;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 认证/审计对象在真实 PostgreSQL（新 V1，bigint 主键）上的读写验证。
 *
 * <p>H2 的隐式类型转换会掩盖 varchar/bigint 绑定错误；本 IT 用应用角色 + 真实
 * {@code bigint} 列插入 User / AuthToken / TenantMember / AuditLog，断言
 * {@code ASSIGN_ID} 回填、外键引用与可空 actor 均成立。</p>
 *
 * <p>系统表（users/auth_tokens/audit_logs）走 {@link TenantSystemScope} 的 RLS 通道；
 * 租户行由管理员连接播种（对应生产 DB_OWNER_USER 语义）。</p>
 */
@SpringBootTest(classes = AuthIdIT.ItConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class AuthIdIT {

    @Configuration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class})
    @Import({TenantDataSourceWiring.class, MybatisPlusConfig.class})
    @MapperScan({"com.ragagent.auth.mapper", "com.ragagent.audit.mapper"})
    static class ItConfig {
    }

    private static final AtomicLong TENANT_SEQ = new AtomicLong(9300);

    @Autowired
    private DataSource dataSource;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private TenantMemberMapper memberMapper;
    @Autowired
    private AuthTokenMapper tokenMapper;
    @Autowired
    private AuditLogMapper auditMapper;

    private long tenantId;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        var pg = PostgresTenantIsolationInfra.start();
        registry.add("spring.datasource.url", () -> PostgresTenantIsolationInfra.appJdbcUrl(pg));
        registry.add("spring.datasource.username", () -> PostgresTenantIsolationInfra.APP_USER);
        registry.add("spring.datasource.password", () -> PostgresTenantIsolationInfra.APP_PASSWORD);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("ragagent.persistence.tenant-line", () -> "off");
        registry.add("ragagent.persistence.tenant-filter-guard", () -> "off");
        registry.add("ragagent.persistence.soft-delete-guard", () -> "off");
    }

    @BeforeAll
    static void startInfra() {
        PostgresTenantIsolationInfra.start();
    }

    @BeforeEach
    void seedTenant() {
        tenantId = TENANT_SEQ.incrementAndGet();
        var pg = PostgresTenantIsolationInfra.start();
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(
                pg.getJdbcUrl(), PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD));
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')",
                tenantId, "auth-id-" + tenantId);
    }

    @Test
    @DisplayName("bigint 主键：ASSIGN_ID 回填、引用列与外键可写、审计 actor 可空")
    void writesAuthRowsWithBigintIds() {
        User user = new User();
        user.setUsername("auth-id-" + tenantId);
        user.setEmail("auth-id-" + tenantId + "@ragagent.test");
        user.setPasswordHash("x");
        user.setTenantId(tenantId);
        user.setIsActive(true);
        user.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        user.setUpdatedAt(user.getCreatedAt());

        TenantMember member = new TenantMember();
        AuthToken token = new AuthToken();
        AuditLog audit = new AuditLog();
        audit.setTenantId(tenantId);
        audit.setAction("auth.id.it");
        audit.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        audit.setDetails(JsonMappers.lenient().createObjectNode());

        TenantSystemScope.run("auth id it seed", () -> {
            userMapper.insert(user);
            member.setUserId(user.getId());
            member.setTenantId(tenantId);
            member.setRole("owner");
            member.setStatus("active");
            member.setJoinedAt(OffsetDateTime.now(ZoneOffset.UTC));
            memberMapper.insert(member);
            token.setUserId(user.getId());
            token.setToken("token-" + tenantId);
            token.setTokenType("access");
            token.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
            tokenMapper.insert(token);
            auditMapper.insert(audit);
        });

        assertThat(user.getId()).isNotNull().isPositive();
        assertThat(member.getId()).isNotNull().isPositive();
        assertThat(token.getId()).isNotNull().isPositive();
        assertThat(audit.getId()).isNotNull().isPositive();
        assertThat(audit.getActorUserId()).isNull();

        TenantSystemScope.call("auth id it read", () -> {
            assertThat(userMapper.selectById(user.getId()).getUsername()).isEqualTo(user.getUsername());
            assertThat(memberMapper.selectById(member.getId()).getUserId()).isEqualTo(user.getId());
            assertThat(tokenMapper.selectById(token.getId()).getUserId()).isEqualTo(user.getId());
            AuditLog read = auditMapper.selectById(audit.getId());
            assertThat(read.getTenantId()).isEqualTo(tenantId);
            assertThat(read.getActorUserId()).isNull();
            return null;
        });
    }
}
