package com.ragagent.session.dto;

/** {@code POST /sessions/{sessionId}/messages/{messageId}/suggestions} 的请求体。 */
public record EnsureSuggestionsRequest(Boolean regenerate) {
}
