package com.ragagent.mcp.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.mcp.domain.McpService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P0-1：MCP 建连任务体的执行租户。
 *
 * <p>对应缺陷：{@code McpClientManager} 用裸虚拟线程建连，调用方 ThreadLocal 不继承，
 * OAuth runtime 的租户读取会抛“缺少上下文”。</p>
 */
class McpConnectScopeTest {

    private static final long CALLER = 910001L;
    private static final long TARGET = 910002L;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("任务体看到目标租户；返回后调用方上下文恢复")
    void bodyRunsInTargetTenantAndRestoresCaller() {
        TenantContext.set(CALLER, new TenantContext.Principal(TenantContext.PrincipalTypes.WEB_USER, "u-1"),
                "owner", false, "u-1", false);
        TenantContextSnapshot snapshot = TenantContextSnapshot.capture();
        AtomicLong seen = new AtomicLong(-1);

        McpClientManager.runForTenant(config(TARGET), snapshot,
                () -> seen.set(TenantContext.currentTenantId()));

        assertThat(seen).hasValue(TARGET);
        assertThat(TenantContext.currentTenantId()).isEqualTo(CALLER);
        assertThat(TenantContext.currentPrincipal().id()).as("principal 不被执行租户覆盖").isEqualTo("u-1");
    }

    @Test
    @DisplayName("任务体异常：异常外抛，调用方上下文仍恢复")
    void exceptionRestoresCaller() {
        TenantContext.set(CALLER, null, null, false, null, false);
        TenantContextSnapshot snapshot = TenantContextSnapshot.capture();

        assertThatThrownBy(() -> McpClientManager.runForTenant(config(TARGET), snapshot, () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class).hasMessage("boom");

        assertThat(TenantContext.currentTenantId()).isEqualTo(CALLER);
    }

    @Test
    @DisplayName("目标租户非法：数据库访问前失败")
    void invalidTenantFailsBeforeBody() {
        TenantContextSnapshot snapshot = TenantContextSnapshot.capture();
        AtomicBoolean ran = new AtomicBoolean();

        assertThatThrownBy(() -> McpClientManager.runForTenant(config(oauthService(0L)), snapshot,
                () -> ran.set(true)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("目标租户");

        assertThat(ran).isFalse();
    }

    @Test
    @DisplayName("虚拟线程 + 建连作用域：OAuth runtime 看到目标租户（P0-1 可证伪用例）")
    void oauthRuntimeSeesTargetTenantInsideConnectScope() throws Exception {
        TenantContext.set(CALLER, new TenantContext.Principal(
                TenantContext.PrincipalTypes.WEB_USER, "u-1"), "owner", false, "u-1", false);
        TenantContextSnapshot snapshot = TenantContextSnapshot.capture();
        var seen = new java.util.concurrent.CopyOnWriteArrayList<Long>();
        com.ragagent.mcp.oauth.store.OAuthRepository repo =
                org.mockito.Mockito.mock(com.ragagent.mcp.oauth.store.OAuthRepository.class);
        org.mockito.Mockito.when(repo.getClient(org.mockito.ArgumentMatchers.anyLong(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(inv -> {
                    seen.add(TenantContext.currentTenantId());
                    return null;
                });
        var support = new com.ragagent.mcp.oauth.wiring.McpOAuthSupportImpl(repo);
        McpClientConfig config = new McpClientConfig(service(TARGET), TARGET,
                new TenantContext.Principal(TenantContext.PrincipalTypes.WEB_USER, "u-1"),
                "u-1", support);

        Thread worker = Thread.ofVirtual().start(() -> McpClientManager.runForTenant(
                config, snapshot,
                () -> support.createRuntime(config, service(TARGET), "https://mcp.example.test/sse")));
        worker.join();

        assertThat(seen).containsExactly(TARGET);
        assertThat(TenantContext.currentTenantId()).isEqualTo(CALLER);
    }

    private static McpService service(long tenantId) {
        McpService service = new McpService();
        service.setId("svc-1");
        service.setTenantId(tenantId);
        service.setName("svc");
        service.setUrl("https://mcp.example.test/sse");
        return service;
    }

    private static McpService oauthService(long tenantId) {
        McpService service = service(tenantId);
        com.ragagent.mcp.domain.McpAuthConfig auth = new com.ragagent.mcp.domain.McpAuthConfig();
        auth.setAuthType(com.ragagent.mcp.domain.McpAuthType.OAUTH);
        service.setAuthConfig(auth);
        return service;
    }

    private static McpClientConfig config(long tenantId) {
        return config(service(tenantId));
    }

    private static McpClientConfig config(McpService service) {
        return new McpClientConfig(service, service.getTenantId(), null, null, null);
    }
}
