package com.ragagent.favorite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.TestSchema;
import com.ragagent.favorite.domain.UserResourceFavorite;
import com.ragagent.favorite.mapper.UserResourceFavoriteMapper;
import com.ragagent.framework.tenant.TenantContext;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Task 1 试点：XML statement 必须经过 TenantLine 自动注入（H2 侧证据）。
 *
 * <p>测试配置默认 {@code tenant-line=off}；本类显式打开 auto，验证 XML 注册的
 * statement 与注解时代一样被改写。关键断言是“显式参数与当前租户不一致时读不到”——
 * 只有注入真的发生才会为空。</p>
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
class FavoriteXmlTenantLineTest {

    private static final long TENANT_A = 20001L;
    private static final long TENANT_B = 20002L;
    private static final String USER = "xml-tenant-probe";
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 3, 12, 0, 0, 0, ZoneOffset.UTC);

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserResourceFavoriteMapper mapper;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("XML insert/list/find/delete 在 auto 档下被 TenantLine 改写")
    void xmlStatementsAreTenantRewritten() {
        asTenant(TENANT_A);
        mapper.insert(favorite(TENANT_A, 11L));
        assertThat(mapper.list(USER, TENANT_A, "kb")).hasSize(1);

        asTenant(TENANT_B);
        mapper.insert(favorite(TENANT_B, 12L));
        assertThat(mapper.list(USER, TENANT_B, "kb"))
                .as("本租户行可见").hasSize(1);

        assertThat(mapper.list(USER, TENANT_A, "kb"))
                .as("显式参数是 A 但当前租户是 B：只有注入生效才为空").isEmpty();
        assertThat(mapper.find(USER, TENANT_A, "kb", 11L))
                .as("显式参数是 A 但当前租户是 B：跨租户 find 不可见").isNull();

        asTenant(TENANT_A);
        assertThat(mapper.delete(USER, TENANT_B, "kb", 12L))
                .as("跨租户 delete 命中 0 行（显式 B + 注入 A 的合取）").isZero();
        assertThat(mapper.delete(USER, TENANT_A, "kb", 11L)).isEqualTo(1);
        assertThat(mapper.list(USER, TENANT_A, "kb")).isEmpty();
    }

    @Test
    @DisplayName("auto 档缺租户上下文：XML statement 直接抛错（不放行）")
    void missingTenantContextFailsClosed() {
        TenantContext.clear();
        assertThatThrownBy(() -> mapper.list(USER, TENANT_A, "kb"))
                .as("缺上下文必须 fail-loud，不能返回空集合假装安全")
                .isInstanceOf(org.mybatis.spring.MyBatisSystemException.class)
                .hasRootCauseInstanceOf(
                        com.baomidou.mybatisplus.core.exceptions.MybatisPlusException.class);
    }

    private static void asTenant(long tenantId) {
        TenantContext.set(tenantId, TenantContext.webUserPrincipal("1"), "owner", false, "1", false);
    }

    private static UserResourceFavorite favorite(long tenantId, long resourceId) {
        UserResourceFavorite value = new UserResourceFavorite();
        value.setUserId(USER);
        value.setTenantId(tenantId);
        value.setResourceType("kb");
        value.setResourceId(resourceId);
        value.setCreatedAt(NOW);
        return value;
    }
}
