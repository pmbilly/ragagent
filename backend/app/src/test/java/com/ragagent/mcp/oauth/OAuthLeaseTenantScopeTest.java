package com.ragagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.mcp.domain.McpOAuthToken;
import com.ragagent.mcp.oauth.store.OAuthRepository;
import com.ragagent.mcp.protocol.McpContext;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P0 残留证据：OAuth refresh lease 的获取与释放在同一租户作用域内。
 *
 * <p>刷新失败也必须先释放租约，且释放时仍看到目标租户——否则并发刷新会被下一个
 * 所有者重复执行，或者租约释放落到无上下文线程后静默失败。</p>
 */
class OAuthLeaseTenantScopeTest {

    private static final long TENANT = 910001L;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("刷新失败：acquire 与 release 都看到目标租户，退出后上下文恢复")
    void leaseAcquireAndReleaseStayInTargetTenant() {
        OAuthRepository repo = mock(OAuthRepository.class);
        McpOAuthToken row = new McpOAuthToken();
        row.setAccessToken("access-1");
        row.setRefreshToken("refresh-1");
        row.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(5));
        when(repo.getTokenForPrincipal(anyLong(), any(), anyString())).thenReturn(row);

        List<Long> seen = new CopyOnWriteArrayList<>();
        when(repo.tryAcquireTokenRefreshLease(anyLong(), any(), anyString(), anyString(), any()))
                .thenAnswer(invocation -> {
                    seen.add(TenantContext.currentTenantId());
                    return true;
                });
        doAnswer(invocation -> {
            seen.add(TenantContext.currentTenantId());
            return null;
        }).when(repo).releaseTokenRefreshLease(anyLong(), any(), anyString(), anyString());

        OAuthHandler handler = mock(OAuthHandler.class);
        when(handler.refreshToken(any(), eq("refresh-1")))
                .thenThrow(new RuntimeException("boom"));
        OAuthRuntime runtime = new OAuthRuntime(repo, TENANT,
                new TenantContext.Principal(TenantContext.PrincipalTypes.WEB_USER, "u-1"),
                "svc-1", "https://mcp.example.test", new OAuthConfig());

        TenantContextSnapshot caller = TenantContextSnapshot.capture();
        assertThatThrownBy(() -> TenantScope.run(caller.withTenantId(TENANT),
                () -> runtime.ensureFreshWith(McpContext.none(), true, handler)))
                .isInstanceOf(RuntimeException.class);

        assertThat(seen).as("acquire + release 各一次，且都带目标租户")
                .containsExactly(TENANT, TENANT);
        assertThat(TenantContext.currentTenantId()).as("退出后恢复为空").isNull();
    }
}
