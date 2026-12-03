package com.ragagent.mcp.repository;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.TestSchema;
import com.ragagent.framework.error.BizException;
import com.ragagent.mcp.domain.McpToolApproval;
import com.ragagent.mcp.domain.McpToolPolicyPatch;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * MCP 工具审批仓储语义。
 *
 * <p>核心是 UpsertPolicy 的四条语义：缺行 = enabled、插入的显式 false、补丁只动自己那一列、
 * 并发列补丁互不覆盖。</p>
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
class McpToolApprovalRepositoryTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private McpToolApprovalRepository repo;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        com.ragagent.framework.tenant.TenantContext.set(1L, null, null, false, null, false);
    }

    @org.junit.jupiter.api.AfterEach
    void clearTenantContext() {
        com.ragagent.framework.tenant.TenantContext.clear();
    }

    @Test
    void isEnabledDefaultsTrue() {
        assertTrue(repo.isEnabled(1, 1L, "tool"), "缺行 = enabled（向后兼容）");
        assertFalse(repo.isRequired(1, 1L, "tool"), "缺行 = 不需要审批");
    }

    @Test
    void upsertPolicyInsertDefaults() {
        repo.upsertPolicy(1, 1L, "only-require", new McpToolPolicyPatch(true, null));
        assertTrue(repo.isEnabled(1, 1L, "only-require"),
                "只设 approval 时新行必须保持 enabled=true");
        assertTrue(repo.isRequired(1, 1L, "only-require"));

        repo.upsertPolicy(1, 1L, "only-enabled", new McpToolPolicyPatch(null, false));
        assertFalse(repo.isEnabled(1, 1L, "only-enabled"),
                "enabled=false 必须真的写进 DB（不能因为默认值被省略）");
        assertFalse(repo.isRequired(1, 1L, "only-enabled"),
                "只设 enabled 时新行必须保持 require_approval=false");
    }

    @Test
    void upsertPolicyPreservesOtherColumn() {
        repo.upsertPolicy(1, 1L, "tool", new McpToolPolicyPatch(null, false));
        repo.upsertPolicy(1, 1L, "tool", new McpToolPolicyPatch(true, null));

        assertFalse(repo.isEnabled(1, 1L, "tool"),
                "approval 补丁不得把已禁用的工具重新启用");
        assertTrue(repo.isRequired(1, 1L, "tool"));

        repo.upsertPolicy(1, 1L, "tool", new McpToolPolicyPatch(null, true));
        assertTrue(repo.isRequired(1, 1L, "tool"),
                "enabled 补丁不得清掉 require_approval");
    }

    @Test
    void concurrentColumnPatches() throws Exception {
        repo.upsertPolicy(1, 1L, "tool", new McpToolPolicyPatch(false, true));

        CompletableFuture<Void> disable = CompletableFuture.runAsync(
                () -> asTenant(() -> repo.upsertPolicy(1, 1L, "tool",
                        new McpToolPolicyPatch(null, false))));
        CompletableFuture<Void> approve = CompletableFuture.runAsync(
                () -> asTenant(() -> repo.upsertPolicy(1, 1L, "tool",
                        new McpToolPolicyPatch(true, null))));
        CompletableFuture.allOf(disable, approve).join();

        assertFalse(repo.isEnabled(1, 1L, "tool"));
        assertTrue(repo.isRequired(1, 1L, "tool"));
    }

    /** ForkJoin 线程不继承请求上下文：异步任务自己建立租户作用域。 */
    private static void asTenant(Runnable body) {
        com.ragagent.framework.tenant.TenantContext.set(1L, null, null, false, null, false);
        try {
            body.run();
        } finally {
            com.ragagent.framework.tenant.TenantContext.clear();
        }
    }

    @Test
    void upsertPolicyRejectsEmptyPatchAndMissingKeys() {
        assertThrows(BizException.class,
                () -> repo.upsertPolicy(1, 1L, "tool", new McpToolPolicyPatch(null, null)));
        assertThrows(BizException.class,
                () -> repo.upsertPolicy(1, null, "tool", new McpToolPolicyPatch(true, null)));
        assertThrows(BizException.class,
                () -> repo.upsertPolicy(1, 1L, "", new McpToolPolicyPatch(true, null)));
    }

    @Test
    void listByServiceOrdersByToolName() {
        repo.upsertPolicy(1, 1L, "b", new McpToolPolicyPatch(true, null));
        repo.upsertPolicy(1, 1L, "a", new McpToolPolicyPatch(null, false));
        repo.upsertPolicy(2, 1L, "c", new McpToolPolicyPatch(true, null));

        List<McpToolApproval> rows = repo.listByService(1, 1L);
        org.junit.jupiter.api.Assertions.assertEquals(2, rows.size());
        org.junit.jupiter.api.Assertions.assertEquals("a", rows.get(0).getToolName());
        org.junit.jupiter.api.Assertions.assertEquals("b", rows.get(1).getToolName());
    }
}
