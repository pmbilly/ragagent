package com.ragagent.mcp.service;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.mcp.api.McpCode;

/**
 * 目录快照语义错误。
 *
 * <p>用 {@link Kind} 枚举做身份判定。
 * handler 层据此把错误映射成 HTTP 响应——<b>注意 refresh 与否会改变默认分支的文案，
 * 这个上下文只有 handler 知道</b>，所以这里把 Kind 暴露出去而不是把文案写死。</p>
 *
 * <p>工厂直接携带 {@link McpCode} 业务码；不经 handler 映射的路径（聊天链路等）
 * 由渲染边界按请求语言渲染。</p>
 */
public class McpMetadataException extends BizException {

    /** 错误类别 */
    public enum Kind {
        /** ErrMCPServiceNotFound："MCP service not found" */
        SERVICE_NOT_FOUND,
        /** ErrMCPOAuthPrincipalRequired：OAuth 目录缺少已认证 principal */
        PRINCIPAL_REQUIRED,
        /** 上游要求 OAuth 授权（401 + RFC 9728 元数据广告）——文案要可操作 */
        OAUTH_REQUIRED,
        /** ErrMCPMetadataStorage：元数据仓储不可用 */
        STORAGE_UNAVAILABLE,
        /** ErrMCPMetadataConnectionChanged：刷新期间连接配置被改 */
        CONNECTION_CHANGED,
        /** ErrMCPMetadataTooLarge：序列化目录超过 8 MiB */
        TOO_LARGE,
        /** ErrMCPMetadataInvalidTools：工具名为空或重复 */
        INVALID_TOOLS,
        /** 其它（默认分支） */
        OTHER
    }

    private final Kind kind;

    private McpMetadataException(Kind kind, AppError appError) {
        super(appError);
        this.kind = kind;
    }

    private McpMetadataException(Kind kind, McpCode code, Object... args) {
        this(kind, AppError.of(code, code.httpStatus(), args));
    }

    public Kind kind() {
        return kind;
    }

    private McpMetadataException withDetails(Object details) {
        return new McpMetadataException(kind, appError().withDetails(details));
    }

    // ── 哨兵文案（诊断/日志用，与 HTTP 文案不同） ──────────────

    public static final String MSG_SERVICE_NOT_FOUND = "MCP service not found";
    public static final String MSG_PRINCIPAL_REQUIRED =
            "OAuth metadata requires an authenticated principal";
    public static final String MSG_STORAGE_UNAVAILABLE = "MCP metadata storage is unavailable";
    public static final String MSG_CONNECTION_CHANGED = "MCP connection changed during refresh";
    public static final String MSG_TOO_LARGE = "MCP metadata exceeds the 8 MiB storage limit";
    public static final String MSG_INVALID_TOOLS =
            "MCP directory contains empty or duplicate tool names";

    // ── 工厂：业务码 + HTTP 语义（与 HTTP 响应契约一致） ─────────────────

    /** 404 语义：「MCP service not found」。 */
    public static McpMetadataException serviceNotFound() {
        return new McpMetadataException(Kind.SERVICE_NOT_FOUND, McpCode.SERVICE_NOT_FOUND);
    }

    /** 401 语义：「OAuth metadata requires an authenticated user」。 */
    public static McpMetadataException principalRequired() {
        return new McpMetadataException(Kind.PRINCIPAL_REQUIRED, McpCode.METADATA_PRINCIPAL_REQUIRED);
    }

    /** 503 语义：「MCP metadata storage is unavailable」。 */
    public static McpMetadataException storageUnavailable() {
        return new McpMetadataException(Kind.STORAGE_UNAVAILABLE, McpCode.METADATA_STORAGE_UNAVAILABLE);
    }

    /** 409 语义：「MCP connection changed during refresh; ...」。 */
    public static McpMetadataException connectionChanged() {
        return new McpMetadataException(Kind.CONNECTION_CHANGED, McpCode.METADATA_CONNECTION_CHANGED);
    }

    /** 400 语义：「MCP directory is invalid or too large」。 */
    public static McpMetadataException invalidOrTooLarge(Kind kind) {
        return new McpMetadataException(kind, McpCode.METADATA_INVALID_OR_TOO_LARGE);
    }

    /** refresh=false 时的兜底（读取失败）。 */
    public static McpMetadataException readFailed() {
        return new McpMetadataException(Kind.OTHER, McpCode.METADATA_READ_FAILED);
    }

    /**
     * 上游要求 OAuth 授权：文案必须**可操作**，区别于刷新的通用失败文案。
     *
     * <p>实案（点检）：服务未授权时元数据刷新只回
     * "Failed to refresh MCP tools. Check the connection and try again."，用户看不出
     * 要先去授权；根因是刷新路径把 {@code McpOAuthRequiredException} 包成了
     * {@code FrameworkCode.INTERNAL_SERVER}，handler 落到 OTHER 默认分支。本工厂即该信号的
     * 出口（{@code McpMetadataService.refreshFailure} 负责识别）。
     * detail 是上游 RFC 9728 广告（协议字段，不翻译）。</p>
     */
    public static McpMetadataException oauthRequired(String detail) {
        return new McpMetadataException(Kind.OAUTH_REQUIRED, McpCode.METADATA_OAUTH_REQUIRED)
                .withDetails(detail);
    }
}
