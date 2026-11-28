package com.ragagent.session.dto;

/** {@code POST /sessions/{sessionId}/suggestion-events} 的请求体。 */
public record SuggestionEventRequest(String suggestionSetId, String questionId, String eventType) {
}
