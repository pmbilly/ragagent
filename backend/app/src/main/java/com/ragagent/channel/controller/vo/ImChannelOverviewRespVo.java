package com.ragagent.channel.controller.vo;

import java.time.OffsetDateTime;

/**
 * 跨 agent 渠道总览行（IMChannelSummary + {@code agentName}）：凭据不出行。
 */
public record ImChannelOverviewRespVo(
        String id,
        Long tenantId,
        String agentId,
        String agentName,
        String platform,
        String name,
        boolean enabled,
        String mode,
        String outputMode,
        String sessionMode,
        String botIdentity,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
