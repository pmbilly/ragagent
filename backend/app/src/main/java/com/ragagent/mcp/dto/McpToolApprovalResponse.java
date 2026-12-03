package com.ragagent.mcp.dto;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.mcp.domain.McpToolApproval;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

/** MCP 工具审批策略响应：字段名/顺序对齐实体既有 JSON。 */
public record McpToolApprovalResponse(
        String id,
        @Schema(type = "string") Long tenantId,
        String serviceId,
        String toolName,
        boolean requireApproval,
        boolean enabled,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    public static McpToolApprovalResponse from(McpToolApproval row) {
        return new McpToolApprovalResponse(
                IdCodec.format(row.getId()),
                row.getTenantId(),
                IdCodec.format(row.getServiceId()),
                row.getToolName(),
                row.isRequireApproval(),
                row.isEnabled(),
                row.getCreatedAt(),
                row.getUpdatedAt());
    }
}
