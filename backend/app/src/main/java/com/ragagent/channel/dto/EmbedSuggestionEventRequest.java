package com.ragagent.channel.dto;

/** {@code POST /embed/.../suggestion-events} 的请求体。 */
public record EmbedSuggestionEventRequest(
        String suggestionSetId, String questionId, String eventType) {
}
