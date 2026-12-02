package com.ragagent.memory.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.memory.service.write.MemoryScopeExceptions;
import com.ragagent.memory.service.write.MemoryScopes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * C 端客户的记忆主体：主体类型 {@code customer} 直接决定 subjectId，不需要额外映射。
 */
class MemoryCustomerSubjectTest {

    private static final long TENANT = 7L;

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    private void bind(String type, String id) {
        TenantContext.set(TENANT, new TenantContext.Principal(type, id), "viewer", false, "", false);
    }

    @Test
    void customerPrincipalYieldsCustomerSubject() {
        bind(TenantContext.PrincipalTypes.CUSTOMER, "cus-1");

        var scope = MemoryScopes.resolve();

        assertThat(scope.tenantId()).isEqualTo(TENANT);
        assertThat(scope.subjectId()).isEqualTo("customer:cus-1");
    }

    @Test
    void anonymousEmbedVisitorKeepsItsOwnSubject() {
        bind(TenantContext.PrincipalTypes.EMBED_VISITOR, "visitor-9");

        assertThat(MemoryScopes.resolve().subjectId()).isEqualTo("embed_visitor:visitor-9");
    }

    @Test
    void customerSubjectIsTrimmedAndRejectsBlank() {
        bind(TenantContext.PrincipalTypes.CUSTOMER, "  cus-2  ");

        assertThat(MemoryScopes.resolve().subjectId()).isEqualTo("customer:cus-2");

        bind(TenantContext.PrincipalTypes.CUSTOMER, "   ");
        org.assertj.core.api.Assertions.assertThatThrownBy(MemoryScopes::resolve)
                .isInstanceOf(MemoryScopeExceptions.NoScope.class);
    }
}
