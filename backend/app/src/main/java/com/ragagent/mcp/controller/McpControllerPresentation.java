package com.ragagent.mcp.controller;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.mcp.api.McpCode;
import com.ragagent.mcp.dto.RoleVisibility;
import java.util.Locale;
import org.springframework.http.ResponseEntity;

/**
 * MCP 服务双控制器（{@code McpServiceController} / {@code McpServiceAdminController}）
 * 共享的无状态 HTTP 件：租户/脱敏/文案与响应工具。只放纯函数。
 */
final class McpControllerPresentation {

    private McpControllerPresentation() {
    }

    /** 租户 ID 缺失或为 0 时抛 400 */
    static long requireTenant() {
        Long tenantId = TenantContext.currentTenantId();
        long value = tenantId == null ? 0L : tenantId;
        if (value == 0) {
            throw BizException.of(McpCode.WORKSPACE_ID_REQUIRED, 400);
        }
        return value;
    }

    static boolean canViewIntegrationSecrets() {
        return RoleVisibility.canViewIntegrationSecrets();
    }

    /**
     * 取业务文案而非包装串：带业务码的异常按 en-US 渲染（兜底文案的 {0} 参数
     * 必须是稳定英文，不能透出派生 key），无码异常保持原文。
     */
    static String rawMessage(RuntimeException e, ErrorMessageRenderer renderer) {
        if (e instanceof BizException be) {
            AppError err = be.appError();
            if (err.hasBusinessCode() && renderer != null) {
                Object[] args = err.messageArgs() == null
                        ? new Object[0] : err.messageArgs().toArray();
                return renderer.render(err.businessCode(), Locale.ENGLISH, args);
            }
            return err.message();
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
