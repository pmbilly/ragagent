package com.ragagent.retrieval.hybrid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.RetrievalCode;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 检索读面的归属校验：同租户放行，解析不到 404，跨租户 403，无租户上下文 400。
 */
class RetrievalScopeGuardTest {

    private static final long CALLER = 10002L;

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private static KnowledgeBaseSearchFacts kb(String id, Long tenantId) {
        return new KnowledgeBaseSearchFacts(id, tenantId, "document", "emb", null, true, true);
    }

    private static void login(long tenantId) {
        TenantContext.set(tenantId, TenantContext.webUserPrincipal("u-1"), "owner",
                false, "u-1", false);
    }

    @Test
    @DisplayName("全部属于当前租户时放行")
    void acceptsSameTenant() {
        login(CALLER);

        assertThatCode(() -> RetrievalScopeGuard.requireOwned(
                List.of("kb-1"), List.of(kb("kb-1", CALLER))))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("解析到但属主租户不同 → 403")
    void rejectsForeignTenant() {
        login(CALLER);

        assertThatThrownBy(() -> RetrievalScopeGuard.requireOwned(
                List.of("kb-1"), List.of(kb("kb-1", CALLER + 1))))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(403);
                    assertThat(e.appError().businessCode()).isEqualTo(FrameworkCode.FORBIDDEN.code());
                });
    }

    @Test
    @DisplayName("请求的 KB 有解析不到的 → 404，不返回部分结果")
    void rejectsUnresolved() {
        login(CALLER);

        assertThatThrownBy(() -> RetrievalScopeGuard.requireOwned(
                List.of("kb-1", "kb-2"), List.of(kb("kb-1", CALLER))))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(404);
                    assertThat(e.appError().businessCode()).isEqualTo(FrameworkCode.NOT_FOUND.code());
                });
    }

    @Test
    @DisplayName("无 Java 租户上下文 → 400，不按无租户放行")
    void rejectsMissingTenantContext() {
        TenantContext.clear();

        assertThatThrownBy(() -> RetrievalScopeGuard.requireOwned(
                List.of("kb-1"), List.of(kb("kb-1", CALLER))))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.appError().businessCode())
                                .isEqualTo(RetrievalCode.TENANT_CONTEXT_MISSING.code()));
    }
}
