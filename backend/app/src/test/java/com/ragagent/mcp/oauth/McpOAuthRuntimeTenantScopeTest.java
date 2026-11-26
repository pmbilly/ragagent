package com.ragagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.mcp.domain.McpService;
import com.ragagent.mcp.oauth.store.OAuthRepository;
import com.ragagent.mcp.oauth.wiring.McpOAuthSupportImpl;
import com.ragagent.mcp.protocol.McpClientConfig;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P0-0 复现：MCP 建连跑在无上下文的虚拟线程里，OAuth runtime 的租户读取看不到目标租户。
 *
 * <p>链路见 {@code McpClientManager.getOrCreateClient} → {@code Thread.ofVirtual()} →
 * {@code connectClient} → {@code McpClientFactory.createClient} →
 * {@code McpOAuthSupportImpl.createRuntime} → {@code OAuthRepository.getClient}。</p>
 *
 * <p>这两个用例是 <b>characterization</b>：第一条证明调用线程能取到租户；第二条证明换成裸虚拟
 * 线程后取不到。P0-1 在 {@code connectClient} 外包 {@code TenantScope} 后，第二条应改为
 * 断言目标租户——改动时只需翻转期望值，不用重写测试。</p>
 */
class McpOAuthRuntimeTenantScopeTest {

    private static final long TENANT = 910001L;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("调用线程：runtime 读到的租户等于上下文")
    void createRuntimeSeesTenantOnCallingThread() {
        TenantContext.set(TENANT, null, null, false, null, false);
        CopyOnWriteArrayList<Long> seen = new CopyOnWriteArrayList<>();
        McpOAuthSupportImpl support = support(seen);

        support.createRuntime(config(support), service(), "https://mcp.example.test/sse");

        assertThat(seen).containsExactly(TENANT);
    }

    @Test
    @DisplayName("裸虚拟线程：runtime 读到空上下文（P0-1 待修）")
    void createRuntimeOnBareVirtualThreadLosesTenant() throws Exception {
        TenantContext.set(TENANT, null, null, false, null, false);
        CopyOnWriteArrayList<Long> seen = new CopyOnWriteArrayList<>();
        McpOAuthSupportImpl support = support(seen);

        Thread worker = Thread.ofVirtual()
                .name("mcp-scope-repro")
                .start(() -> support.createRuntime(config(support), service(),
                        "https://mcp.example.test/sse"));
        worker.join();

        assertThat(seen).as("虚拟线程不继承 ThreadLocal，TenantContext 为空")
                .containsExactly((Long) null);
    }

    private static McpOAuthSupportImpl support(CopyOnWriteArrayList<Long> seen) {
        OAuthRepository repo = mock(OAuthRepository.class);
        when(repo.getClient(anyLong(), anyString())).thenAnswer(invocation -> {
            seen.add(TenantContext.currentTenantId());
            return null;
        });
        return new McpOAuthSupportImpl(repo);
    }

    private static McpClientConfig config(McpOAuthSupportImpl support) {
        return new McpClientConfig(service(), TENANT,
                new TenantContext.Principal(TenantContext.PrincipalTypes.WEB_USER, "u-1"),
                "u-1", support);
    }

    private static McpService service() {
        McpService service = new McpService();
        service.setId("svc-1");
        service.setTenantId(TENANT);
        service.setName("svc");
        service.setUrl("https://mcp.example.test/sse");
        return service;
    }
}
