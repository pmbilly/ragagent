package com.ragagent.mcp.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.mcp.domain.McpService;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * P0-2：MCP 预加载（{@code McpTooling.prepare} 的虚拟池）必须在目录租户作用域内读取服务。
 *
 * <p>裸虚拟线程不继承调用方 ThreadLocal；不建作用域时 lookup 看到空租户，
 * {@code tenant-line=auto} 下会抛“缺少租户上下文”。</p>
 */
class McpPreloadTenantScopeTest {

    private static final long TENANT = 910001L;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("虚拟线程 + preloadSnapshot：lookup 看到目录租户")
    void preloadSeesCatalogTenant() throws Exception {
        TenantContext.clear();
        TenantContextSnapshot caller = TenantContextSnapshot.capture();
        CopyOnWriteArrayList<Long> seen = new CopyOnWriteArrayList<>();
        McpCatalog catalog = catalog(seen);

        Thread worker = Thread.ofVirtual().start(
                () -> McpTooling.preloadSnapshot(catalog, caller, "svc-1"));
        worker.join();

        assertThat(seen).containsExactly(TENANT);
    }

    @Test
    @DisplayName("对照：同一虚拟线程直接 snapshot 看到空租户（修复前行为）")
    void directSnapshotOnBareThreadSeesNoTenant() throws Exception {
        TenantContext.clear();
        CopyOnWriteArrayList<Long> seen = new CopyOnWriteArrayList<>();
        McpCatalog catalog = catalog(seen);

        Thread worker = Thread.ofVirtual().start(() -> catalog.snapshot("svc-1", false));
        worker.join();

        assertThat(seen).containsExactly((Long) null);
    }

    private static McpCatalog catalog(CopyOnWriteArrayList<Long> seen) {
        McpService service = new McpService();
        service.setId("svc-1");
        service.setTenantId(TENANT);
        service.setName("svc");
        service.setEnabled(true);
        return new McpCatalog(TENANT, "p-1", "p-1", List.of(service), null,
                (svc, live) -> List.of(),
                (tenantId, serviceId) -> {
                    seen.add(TenantContext.currentTenantId());
                    return service;
                });
    }
}
