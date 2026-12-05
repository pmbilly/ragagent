package com.ragagent.audit.controller.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

/**
 * 审计行的 HTTP 响应体（15 个键恒输出，键名与声明顺序即线格式）。
 *
 * <p>{@code details} 是 jsonb 原样节点，可空且显式输出 null。
 * {@code actorDisplayName} 是可选增强：解析失败或匿名行整键省略，
 * 不改变既有 15 个键的字节。</p>
 */
public record AuditLogItemVo(
        String id,
        @Schema(type = "string") Long tenantId,
        String actorUserId,
        String actorRole,
        String action,
        String scopeType,
        String scopeId,
        String targetType,
        String targetId,
        String targetUserId,
        String requestPath,
        String requestMethod,
        String outcome,
        JsonNode details,
        OffsetDateTime createdAt,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) String actorDisplayName) {
}
