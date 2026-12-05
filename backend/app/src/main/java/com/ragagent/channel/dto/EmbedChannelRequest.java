package com.ragagent.channel.dto;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * embed 渠道 create/update 请求体。
 *
 * <p>{@code allowedOrigins} 保留 JSON 节点：既可能是字符串数组，也可能是历史 {@code "*"} 形态，
 * 落库列值由服务层按原文本处理。</p>
 */
public record EmbedChannelRequest(
        String name,
        Boolean enabled,
        JsonNode allowedOrigins,
        String welcomeMessage,
        Integer rateLimitPerMinute,
        Integer rateLimitPerDay,
        Integer visitorRateLimitPerMinute,
        Integer visitorRateLimitPerDay,
        String primaryColor,
        String pageTitle,
        String headerTitleMode,
        String authMode,
        Boolean showSuggestedQuestions,
        Boolean showThinking,
        String widgetPosition,
        Boolean allowWebSearch,
        Boolean allowFileUpload,
        String defaultLocale,
        String webhookUrl,
        String webhookSecret,
        String agentId,
        String launcherIcon) {
}
