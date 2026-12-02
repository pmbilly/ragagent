package com.ragagent.memory.service.write;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.tenant.TenantContext;
import org.junit.jupiter.api.Test;

/**
 * 记忆写入门禁：匿名 embed 主体不写，登录主体（web / im / api 外部用户 / 客户）可写。
 */
class MemoryWriteGateTest {

    private static TenantContext.Principal principal(String type) {
        return new TenantContext.Principal(type, "id-1");
    }

    @Test
    void anonymousEmbedSessionsNeverWrite() {
        assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.EMBED_CHANNEL))).isFalse();
        assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.EMBED_VISITOR))).isFalse();
        assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.EMBED_SESSION))).isFalse();
    }

    @Test
    void identifiedPrincipalsCanWrite() {
        assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.CUSTOMER))).isTrue();
        assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.WEB_USER))).isTrue();
        assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.IM_USER))).isTrue();
        assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.API_EXTERNAL_USER))).isTrue();
    }

    @Test
    void missingPrincipalWritesNothing() {
        assertThat(MemoryWriteGate.allows(null)).isFalse();
    }

    @Test
    void embedPrincipalWithCustomerIdWritesAsCustomer() {
        TenantContext.setEmbedIdentity(
                new com.ragagent.framework.tenant.EmbedIdentity("visitor-1", "cus-1"));
        try {
            assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.EMBED_SESSION))).isTrue();
            assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.EMBED_CHANNEL))).isTrue();
            assertThat(MemoryWriteGate.allows(principal(TenantContext.PrincipalTypes.EMBED_VISITOR))).isTrue();
        } finally {
            TenantContext.clear();
        }
    }
}
