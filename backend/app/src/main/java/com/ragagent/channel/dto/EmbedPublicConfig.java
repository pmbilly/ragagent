package com.ragagent.channel.dto;

import java.util.List;

/**
 * 公开渠道配置视图（字段序即线格式键序；全部键恒输出）。
 *
 * <p>由 {@code EmbedChannelService.publicConfig} 装配；独立成文件是为了不让
 * EmbedChannelService 越过 600 行大文件棘轮。</p>
 */
public record EmbedPublicConfig(
        String channelId,
        String name,
        String displayTitle,
        List<String> knowledgeBaseIds,
        String agentId,
        String agentName,
        String agentAvatar,
        String welcomeMessage,
        String primaryColor,
        String pageTitle,
        String headerTitleMode,
        String authMode,
        boolean showSuggestedQuestions,
        boolean showThinking,
        List<String> allowedOrigins,
        String widgetPosition,
        boolean allowWebSearch,
        boolean allowFileUpload,
        boolean agentWebSearchEnabled,
        boolean agentImageUploadEnabled,
        boolean agentStarterQuestionsEnabled,
        boolean agentFollowUpQuestionsEnabled,
        String defaultLocale,
        String launcherIcon) {
}
