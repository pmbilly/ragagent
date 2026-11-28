package com.ragagent.channel.dto;

/** {@code POST /embed/.../suggestions} 的请求体（ensure 语义）。 */
public record EmbedEnsureSuggestionsRequest(Boolean regenerate) {
}
