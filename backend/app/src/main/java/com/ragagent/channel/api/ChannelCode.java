package com.ragagent.channel.api;

import com.ragagent.framework.error.DomainCode;

/**
 * channel 域业务码（模块号 017）：embed 渠道管理面与公开面、访客会话门、
 * IM 渠道 CRUD 与微信扫码状态。
 *
 * <p>第三方平台回调的 ACK 原文不在此列（协议面，原样透出）；本枚举只覆盖
 * 本产品用户侧 API 的错误响应。</p>
 */
public enum ChannelCode implements DomainCode {

    // ── 通用与 embed 管理面 ──

    /** 401 unauthorized */
    UNAUTHORIZED(1001017001, 401),
    /** 400 invalid json */
    INVALID_JSON(1001017002, 400),
    /** 400 invalid request body */
    INVALID_REQUEST_BODY(1001017003, 400),
    /** 500 failed to prepare request */
    PREPARE_REQUEST_FAILED(1001017004, 500),
    /** 404 embed channel not found */
    EMBED_CHANNEL_NOT_FOUND(1001017005, 404),
    /** 403 embed channel is disabled */
    EMBED_CHANNEL_DISABLED(1001017006, 403),
    /** 500 operation failed */
    OPERATION_FAILED(1001017007, 500),

    // ── embed 渠道配置校验 ──

    /** 400 at least one allowed origin is required */
    ALLOWED_ORIGIN_REQUIRED(1001017008, 400),
    /** 400 wildcard origin '*' is not allowed in production */
    WILDCARD_ORIGIN_FORBIDDEN(1001017009, 400),
    /** 400 invalid allowed origin: "{0}" */
    ALLOWED_ORIGIN_INVALID(1001017010, 400),
    /** 400 invalid auth mode */
    AUTH_MODE_INVALID(1001017011, 400),
    /** 400 invalid embed webhook URL: {0} */
    WEBHOOK_URL_INVALID(1001017012, 400),
    /** 400 invalid embed launcher icon: {0} */
    LAUNCHER_ICON_INVALID(1001017013, 400),

    // ── embed 访客会话门 ──

    /** 400 session_id is required */
    SESSION_ID_REQUIRED(1001017014, 400),
    /** 404 session not found */
    SESSION_NOT_FOUND(1001017015, 404),
    /** 403 session not allowed for this embed channel */
    SESSION_NOT_ALLOWED(1001017016, 403),
    /** 403 session signature invalid */
    SESSION_SIGNATURE_INVALID(1001017017, 403),
    /** 400 invalid embed visitor id */
    INVALID_VISITOR_ID(1001017018, 400),
    /** 400 unsupported event type */
    UNSUPPORTED_EVENT_TYPE(1001017019, 400),

    // ── embed 公开面 ──

    /** 403 publish token required */
    PUBLISH_TOKEN_REQUIRED(1001017020, 403),
    /** 503 session tokens unavailable */
    SESSION_TOKENS_UNAVAILABLE(1001017021, 503),
    /** 500 failed to issue session token */
    SESSION_TOKEN_ISSUE_FAILED(1001017022, 500),
    /** 500 failed to load suggested questions */
    SUGGESTED_QUESTIONS_FAILED(1001017023, 500),
    /** 400 chunk_id is required */
    CHUNK_ID_REQUIRED(1001017024, 400),
    /** 404 chunk not found */
    CHUNK_NOT_FOUND(1001017025, 404),
    /** 403 chunk not accessible */
    CHUNK_NOT_ACCESSIBLE(1001017026, 403),
    /** 403 customer disabled */
    CUSTOMER_DISABLED(1001017027, 403),
    /** 500 failed to create session */
    SESSION_CREATE_FAILED(1001017028, 500),
    /** 500 failed to delete session */
    SESSION_DELETE_FAILED(1001017029, 500),
    /** 500 failed to load sessions */
    SESSION_LIST_FAILED(1001017030, 500),
    /** 401 customer token required */
    CUSTOMER_TOKEN_REQUIRED(1001017031, 401),
    /** 500 failed to claim sessions */
    SESSION_CLAIM_FAILED(1001017032, 500),

    // ── 换票被拒（required 渠道） ──

    /** 403 customer token required（换票面，与访客会话门的 401 拆码） */
    TICKET_CUSTOMER_TOKEN_REQUIRED(1001017033, 403),
    /** 401 invalid customer token */
    TICKET_CUSTOMER_TOKEN_INVALID(1001017034, 401),

    // ── IM 渠道 ──

    /** 400 agent_id is required */
    AGENT_ID_REQUIRED(1001017035, 400),
    /** 400 field 'platform' is required */
    PLATFORM_REQUIRED(1001017036, 400),
    /** 400 platform must be one of: 'dingtalk', 'feishu', 'lark', 'mattermost', 'qqbot', 'slack', 'telegram', 'wechat', 'wecom', 'yunzhijia' */
    INVALID_PLATFORM(1001017037, 400),
    /** 409 this bot is already bound to channel {0} ({1}); each bot can only be connected to one channel */
    DUPLICATE_BOT(1001017038, 409),
    /** 500 failed to create channel */
    CREATE_CHANNEL_FAILED(1001017039, 500),
    /** 500 failed to list channels */
    LIST_CHANNELS_FAILED(1001017040, 500),
    /** 400 channel id is required */
    CHANNEL_ID_REQUIRED(1001017041, 400),
    /** 404 channel not found */
    CHANNEL_NOT_FOUND(1001017042, 404),
    /** 400 agent not found */
    AGENT_NOT_FOUND(1001017043, 400),
    /** 500 failed to update channel */
    UPDATE_CHANNEL_FAILED(1001017044, 500),
    /** 500 failed to toggle channel */
    TOGGLE_CHANNEL_FAILED(1001017045, 500),
    /** 500 failed to delete channel */
    DELETE_CHANNEL_FAILED(1001017046, 500),

    // ── 微信扫码 ──

    /** 400 qrcode is required */
    QRCODE_REQUIRED(1001017047, 400),
    /** 500 failed to check QR code status */
    QRCODE_STATUS_FAILED(1001017048, 500),
    /** 500 failed to generate QR code: wechat iLink integration is not wired */
    QRCODE_GENERATE_UNWIRED(1001017049, 500),
    /** 500 failed to generate QR code: {0} */
    QRCODE_GENERATE_FAILED(1001017050, 500),

    // ── 其余渠道校验 ──

    /** 401 invalid embed channel or token（EmbedAuth 门） */
    TOKEN_INVALID(1001017051, 401),
    /** 400 grace seconds must be an integer */
    GRACE_SECONDS_INTEGER(1001017052, 400),
    /** 400 grace seconds must be between 0 and {0} */
    GRACE_SECONDS_RANGE(1001017053, 400),
    /** 400 SSO secret is required for this login mode */
    SSO_SECRET_REQUIRED(1001017054, 400),

    // ── 过滤器直写面（EmbedAuthFilter） ──

    /** 400 channel_id is required */
    FILTER_CHANNEL_ID_REQUIRED(1001017055, 400),
    /** 401 embed publish token is required */
    FILTER_PUBLISH_TOKEN_REQUIRED(1001017056, 401),
    /** 403 origin not allowed */
    ORIGIN_NOT_ALLOWED(1001017057, 403),
    /** 429 rate limit exceeded, please try again later */
    RATE_LIMIT_EXCEEDED(1001017058, 429),
    /** 429 daily request limit exceeded, please try again later */
    DAILY_LIMIT_EXCEEDED(1001017059, 429),
    /** 500 workspace unavailable */
    WORKSPACE_UNAVAILABLE(1001017060, 500);

    private final int code;
    private final int httpStatus;

    ChannelCode(int code, int httpStatus) {
        this.code = code;
        this.httpStatus = httpStatus;
    }

    @Override
    public int code() {
        return code;
    }

    /** 该场景的 HTTP 语义（BizException.of 调用方的标准状态）。 */
    public int httpStatus() {
        return httpStatus;
    }

}
