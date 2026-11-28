package com.ragagent.channel.dto;

/** {@code POST /embed/{channelId}/sessions/{sessionId}/events} 的请求体。 */
public record EmbedEventRequest(String type, String sessionId, String query, String content) {
}
