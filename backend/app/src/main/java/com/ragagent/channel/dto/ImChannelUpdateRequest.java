package com.ragagent.channel.dto;

import com.fasterxml.jackson.databind.JsonNode;

/** {@code PUT /im-channels/{id}} 的请求体（字段为 null 表示不改动）。 */
public record ImChannelUpdateRequest(
        String name,
        String mode,
        String outputMode,
        String sessionMode,
        String knowledgeBaseId,
        JsonNode credentials,
        Boolean enabled,
        String agentId) {
}
