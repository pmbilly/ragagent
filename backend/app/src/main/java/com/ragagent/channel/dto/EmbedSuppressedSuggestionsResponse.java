package com.ragagent.channel.dto;

import java.util.List;

/** 渠道关闭推荐问题时的占位响应：{questions,status,suppressionReason}。 */
public record EmbedSuppressedSuggestionsResponse(
        List<Object> questions, String status, String suppressionReason)
        implements EmbedSuggestionResult {
}
