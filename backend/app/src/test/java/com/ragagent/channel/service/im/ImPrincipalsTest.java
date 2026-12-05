package com.ragagent.channel.service.im;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * IM 合成主体：同租户不同 openid 必须得到不同主体（记忆按人隔离）。
 */
class ImPrincipalsTest {

    private static final long TENANT = 88L;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void subjectCarriesPlatformAndOpenId() {
        assertThat(ImPrincipals.subject("wecom", "openid-1", TENANT)).isEqualTo("wecom:openid-1");
        assertThat(ImPrincipals.subject("slack", "openid-1", TENANT))
                .isNotEqualTo(ImPrincipals.subject("wecom", "openid-1", TENANT));
    }

    @Test
    void missingOpenIdFallsBackToTenantSubject() {
        assertThat(ImPrincipals.subject("wecom", "", TENANT)).isEqualTo("system-" + TENANT);
        assertThat(ImPrincipals.subject("wecom", null, TENANT)).isEqualTo("system-" + TENANT);
    }


    @Test
    void boundCustomerSwitchesSubjectToCustomer() {
        ImPrincipals.bind(TENANT, "slack", "U-1", "42");

        assertThat(TenantContext.currentPrincipal().type())
                .isEqualTo(TenantContext.PrincipalTypes.CUSTOMER);
        assertThat(TenantContext.currentPrincipal().id()).isEqualTo("42");
        assertThat(TenantContext.currentUserId()).isEqualTo("customer:42");
    }

    @Test
    void bindSetsImUserPrincipalAndUserId() {
        ImPrincipals.bind(TENANT, "feishu", "ou_9");

        assertThat(TenantContext.currentTenantId()).isEqualTo(TENANT);
        assertThat(TenantContext.currentPrincipal().type())
                .isEqualTo(TenantContext.PrincipalTypes.IM_USER);
        assertThat(TenantContext.currentPrincipal().id()).isEqualTo("feishu:ou_9");
        assertThat(TenantContext.currentUserId()).isEqualTo("feishu:ou_9");
    }
}
