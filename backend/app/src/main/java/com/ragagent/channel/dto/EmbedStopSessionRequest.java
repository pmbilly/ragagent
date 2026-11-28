package com.ragagent.channel.dto;

/** {@code POST /embed/{channelId}/sessions/{sessionId}/stop} 的请求体。 */
public record EmbedStopSessionRequest(String messageId) {
}
