package com.ragagent.mcp.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.mcp.dto.RoleVisibility;
import org.springframework.http.ResponseEntity;

/**
 * MCP 服务双控制器（{@code McpServiceController} / {@code McpServiceAdminController}）
 * 共享的无状态 HTTP 件：租户/脱敏/文案与响应工具。只放纯函数。
 */
final class McpControllerSupport {

    private McpControllerSupport() {
    }

    /** 租户 ID 缺失或为 0 时抛 400 */
    static long requireTenant() {
        Long tenantId = TenantContext.currentTenantId();
        long value = tenantId == null ? 0L : tenantId;
        if (value == 0) {
            throw BizException.badRequest("Workspace ID cannot be empty");
        }
        return value;
    }

    static boolean canViewIntegrationSecrets() {
        return RoleVisibility.canViewIntegrationSecrets();
    }

    /** 取业务文案而非包装串 */
    static String rawMessage(RuntimeException e) {
        if (e instanceof BizException be) {
            return be.appError().message();
        }
        return e.getMessage() == null ? "" : e.getMessage();
    }

    /** 成功响应：HTTP 200 + 裸资源。 */
    static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok(body);
    }

    static String sanitize(String value) {
        return LogSanitizer.sanitize(value);
    }
}
