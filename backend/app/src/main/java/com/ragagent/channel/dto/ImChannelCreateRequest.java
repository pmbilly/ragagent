package com.ragagent.channel.dto;

import com.fasterxml.jackson.databind.JsonNode;

/** {@code POST /agents/{id}/im-channels} 的请求体。 */
public record ImChannelCreateRequest(
        String platform,
        String name,
        String mode,
        String outputMode,
        String sessionMode,
        String knowledgeBaseId,
        JsonNode credentials,
        Boolean enabled) {
}
