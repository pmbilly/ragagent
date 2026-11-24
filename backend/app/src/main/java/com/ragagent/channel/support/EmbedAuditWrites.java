package com.ragagent.channel.support;

import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;

/**
 * embed 渠道管理面敏感操作的审计出口（发布令牌/SSO 密钥/登录模式三族动作共用）。
 *
 * <p>尽力而为：写失败只记日志，不影响业务响应（语义与 {@code AuditLogService#logBestEffort}
 * 一致）。操作人取当前请求上下文；**密钥明文永不进 details**。</p>
 */
public final class EmbedAuditWrites {

    private EmbedAuditWrites() {
    }

    /** 写一条渠道管理动作（targetType 恒为 embed_channel）。 */
    public static void adminAction(AuditWritePort port, long tenantId, String action,
                                   String channelId, String detailsJson) {
        port.logBestEffort(new AuditWritePort.AuditRecord(
                tenantId,
                TenantContext.currentUserId() == null ? "" : TenantContext.currentUserId(),
                TenantContext.currentRole() == null ? "" : TenantContext.currentRole(),
                action,
                "embed_channel",
                channelId == null ? "" : LogSanitizer.sanitize(channelId),
                "",
                "",
                "",
                "success",
                detailsJson == null ? "" : detailsJson));
    }
}
