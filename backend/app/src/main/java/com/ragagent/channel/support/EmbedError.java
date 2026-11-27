package com.ragagent.channel.support;

import com.ragagent.channel.api.ChannelCode;

/**
 * embed 管理面的服务层错误：携带业务码与文案参数，由 HTTP 出口按请求语言渲染。
 *
 * <p>{@code Kind} 仍是控制流信号（404/400/403/500 的分派依据），业务码表达具体场景；
 * 不再把英文句子从 service 层透传到响应。</p>
 */
public final class EmbedError extends RuntimeException {

    public enum Kind {
        /** 404 embed channel not found。 */
        CHANNEL_NOT_FOUND,
        /** 400 + 文案参数（webhook URL / launcher icon / auth mode 等校验）。 */
        BAD_REQUEST_TEXT,
        /** 500 operation failed（含 agent 归属失败）。 */
        OPERATION_FAILED,
        /** 403 embed channel is disabled（preview-session 专用分支）。 */
        CHANNEL_DISABLED,
        /** 401 invalid embed channel or token（EmbedAuth 门）。 */
        TOKEN_INVALID,
        /** 503 session tokens unavailable（Redis 不可用）。 */
        SESSION_UNAVAILABLE
    }

    public final Kind kind;

    private final ChannelCode code;
    private final Object[] args;

    private EmbedError(Kind kind, ChannelCode code, Object... args) {
        super(code.messageKey());
        this.kind = kind;
        this.code = code;
        this.args = args;
    }

    /** 业务码（HTTP 出口据此渲染）。 */
    public ChannelCode code() {
        return code;
    }

    /** 文案参数（构造期不预翻译）。 */
    public Object[] args() {
        return args;
    }

    public static EmbedError channelNotFound() {
        return new EmbedError(Kind.CHANNEL_NOT_FOUND, ChannelCode.EMBED_CHANNEL_NOT_FOUND);
    }

    /** 请求体/配置值校验失败。 */
    public static EmbedError validation(ChannelCode code, Object... args) {
        return new EmbedError(Kind.BAD_REQUEST_TEXT, code, args);
    }

    public static EmbedError operationFailed() {
        return new EmbedError(Kind.OPERATION_FAILED, ChannelCode.OPERATION_FAILED);
    }

    public static EmbedError channelDisabled() {
        return new EmbedError(Kind.CHANNEL_DISABLED, ChannelCode.EMBED_CHANNEL_DISABLED);
    }

    public static EmbedError tokenInvalid() {
        return new EmbedError(Kind.TOKEN_INVALID, ChannelCode.TOKEN_INVALID);
    }

    public static EmbedError sessionUnavailable() {
        return new EmbedError(Kind.SESSION_UNAVAILABLE, ChannelCode.SESSION_TOKENS_UNAVAILABLE);
    }

    /** webhook URL 校验失败的错误文案族。 */
    public static EmbedError webhookInvalid(String detail) {
        return validation(ChannelCode.WEBHOOK_URL_INVALID, detail);
    }

    /** launcher icon 校验失败的错误文案族。 */
    public static EmbedError iconInvalid(String detail) {
        return validation(ChannelCode.LAUNCHER_ICON_INVALID, detail);
    }
}
