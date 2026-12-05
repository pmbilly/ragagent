package com.ragagent.channel.service.embed;

/**
 * embed 渠道 update 的字段袋：{@code 0}/null = 未提供（保持原值）。
 *
 * <p>{@code allowedOriginsColumn} 是例外：缺键 = {@code "null"}（整列覆写语义），
 * 只有 handler 明确传 null 才是"不改动"。</p>
 */
public final class EmbedChannelUpdateCommand {

    public String name;
    public String welcomeMessage;
    public String primaryColor;
    public String pageTitle;
    public String headerTitleMode;
    public String authMode;
    public String widgetPosition;
    public String agentId;
    public Boolean enabled;
    public Boolean showSuggested;
    public Boolean showThinking;
    public Boolean allowWebSearch;
    public Boolean allowFileUpload;
    public String defaultLocale;
    public String webhookUrl;
    public String webhookSecret;
    public String launcherIcon;
    public int rateLimitPerMinute;
    public int rateLimitPerDay;
    public int visitorRateLimitPerMinute;
    public int visitorRateLimitPerDay;
    /** 缺键 = "null"（整列覆写语义）；只有 handler 明确传 null 才是"不改动"。 */
    public String allowedOriginsColumn;
}
