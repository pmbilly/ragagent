package com.ragagent.mcp.api;

import com.ragagent.framework.error.DomainCode;

/**
 * mcp 域业务码（模块号 014）：MCP 服务 CRUD、目录快照、OAuth 授权流程、
 * 工具审批决议与逐工具策略、embed 委托面。
 *
 * <p>协议内部契约文案不在此列：{@code McpServiceUrls} 的 SSRF 文案与
 * {@code McpClientManager} 的动态服务名诊断按协议原样透出（上游异常文本只作
 * 模板参数或进日志）；连接测试的业务结果载荷（{@code McpTestResult.message}，
 * 200 响应 data 内）不走错误信封渲染面。</p>
 */
public enum McpCode implements DomainCode {

    // ── 通用与服务面 ──

    /** 400 Workspace ID cannot be empty */
    WORKSPACE_ID_REQUIRED(1001014001, 400, 1000),
    /** 404 MCP service not found */
    SERVICE_NOT_FOUND(1001014002, 404, 1003),
    /** 500 MCP service not found（更新/删除面的内部同文案） */
    SERVICE_LOOKUP_FAILED(1001014003, 500, 1007),
    /** 500 builtin MCP services cannot be updated */
    BUILTIN_UPDATE_DENIED(1001014004, 500, 1007),
    /** 500 builtin MCP services cannot be deleted */
    BUILTIN_DELETE_DENIED(1001014005, 500, 1007),
    /** 500 builtin MCP services cannot have credentials modified */
    BUILTIN_CREDENTIALS_DENIED(1001014006, 500, 1007),
    /** 500 stdio transport is disabled for security reasons; please use SSE or HTTP Streamable transport instead */
    STDIO_DISABLED(1001014007, 500, 1007),
    /** 500 MCP client manager is not available */
    CLIENT_MANAGER_UNAVAILABLE(1001014008, 500, 1007),
    /** 500 failed to validate service outbound URLs */
    OUTBOUND_URL_VALIDATION_FAILED(1001014009, 500, 1007),
    /** 400 MCP service contains an outbound URL that failed the security check */
    OUTBOUND_URL_INVALID(1001014010, 400, 1000),
    /** 400 unknown credential field: {0} */
    UNKNOWN_CREDENTIAL_FIELD(1001014011, 400, 1000),
    /** 500 failed to get MCP client: {0} */
    CLIENT_CREATE_FAILED(1001014012, 500, 1007),
    /** 500 failed to list tools: {0} */
    TOOL_LIST_FAILED(1001014013, 500, 1007),
    /** 500 failed to list resources: {0} */
    RESOURCE_LIST_FAILED(1001014014, 500, 1007),

    // ── 控制器兜底 ──

    /** 500 Failed to create MCP service: {0} */
    CREATE_FAILED(1001014015, 500, 1007),
    /** 500 Failed to list MCP services: {0} */
    LIST_FAILED(1001014016, 500, 1007),
    /** 500 Failed to update MCP service: {0} */
    UPDATE_FAILED(1001014017, 500, 1007),
    /** 500 Failed to fetch updated MCP service: {0} */
    FETCH_UPDATED_FAILED(1001014018, 500, 1007),
    /** 500 Failed to delete MCP service: {0} */
    DELETE_FAILED(1001014019, 500, 1007),
    /** 500 Failed to get MCP service tools: {0} */
    TOOLS_FETCH_FAILED(1001014020, 500, 1007),
    /** 500 Failed to get MCP service resources: {0} */
    RESOURCES_FETCH_FAILED(1001014021, 500, 1007),
    /** 400 {0} failed the security check. If the address is trusted, add its host to SSRF_WHITELIST_EXTRA on the server. */
    SSRF_BLOCKED(1001014022, 400, 1000),
    /** 500 failed to update credentials: {0} */
    CREDENTIALS_UPDATE_FAILED(1001014023, 500, 1007),
    /** 500 failed to clear credential: {0} */
    CREDENTIALS_CLEAR_FAILED(1001014024, 500, 1007),
    /** 500 Failed to list MCP tool approvals（审批策略读失败兜底） */
    TOOL_POLICY_LIST_FAILED(1001014025, 500, 1007),

    // ── 请求体 ──

    /** 400 expected JSON object, got {0} */
    REQUEST_BODY_NOT_OBJECT(1001014026, 400, 1000),
    /** 400 Usage instructions must contain between 1 and 16000 characters */
    USAGE_INSTRUCTIONS_LIMIT(1001014027, 400, 1000),

    // ── 使用说明生成 ──

    /** 400 Sync the MCP tools before generating usage instructions */
    USAGE_NOT_SYNCED(1001014028, 400, 1000),
    /** 500 Failed to read MCP tool policies */
    USAGE_POLICY_READ_FAILED(1001014029, 500, 1007),
    /** 400 no enabled MCP tools are available to summarize */
    USAGE_NO_ENABLED_TOOLS(1001014030, 400, 1000),
    /** 400 Configure an active chat model before generating usage instructions */
    USAGE_MODEL_NOT_CONFIGURED(1001014031, 400, 1000),
    /** 503 Chat model is unavailable */
    USAGE_MODEL_UNAVAILABLE(1001014032, 503, 1008),
    /** 503 Failed to generate usage instructions; try again */
    USAGE_GENERATION_FAILED(1001014033, 503, 1008),
    /** 503 Generated instructions were empty or too long; try again */
    USAGE_GENERATION_INVALID(1001014034, 503, 1008),
    /** 400 failed to serialize MCP usage input: {0} */
    USAGE_INPUT_SERIALIZE_FAILED(1001014035, 400, 1000),

    // ── 目录快照 ──

    /** 401 OAuth metadata requires an authenticated user */
    METADATA_PRINCIPAL_REQUIRED(1001014036, 401, 1001),
    /** 503 MCP metadata storage is unavailable */
    METADATA_STORAGE_UNAVAILABLE(1001014037, 503, 1008),
    /** 409 MCP connection changed during refresh; save the configuration and sync again */
    METADATA_CONNECTION_CHANGED(1001014038, 409, 1005),
    /** 400 MCP directory is invalid or too large */
    METADATA_INVALID_OR_TOO_LARGE(1001014039, 400, 1000),
    /** 400 MCP server requires OAuth authorization; open the service settings and authorize it first */
    METADATA_OAUTH_REQUIRED(1001014040, 400, 1000),
    /** 400 Failed to refresh MCP tools. Check the connection and try again. */
    METADATA_REFRESH_FAILED(1001014041, 400, 1000),
    /** 500 Failed to read MCP metadata */
    METADATA_READ_FAILED(1001014042, 500, 1007),
    /** 403 Refreshing a shared MCP directory requires an administrator */
    SHARED_REFRESH_ADMIN_REQUIRED(1001014043, 403, 1002),
    /** 500 failed to serialize MCP metadata: {0} */
    METADATA_SERIALIZE_FAILED(1001014044, 500, 1007),
    /** 500 could not refresh MCP directory: {0}（内部诊断，用户面由刷新兜底文案覆盖） */
    METADATA_REFRESH_CONNECT_FAILED(1001014045, 500, 1007),
    /** 500 could not refresh complete MCP directory: {0}（内部诊断，同上） */
    METADATA_REFRESH_LIST_FAILED(1001014046, 500, 1007),

    // ── OAuth 流程 ──

    /** 401 authentication required */
    OAUTH_AUTH_REQUIRED(1001014047, 401, 1001),
    /** 400 redirect_uri is required */
    OAUTH_REDIRECT_URI_REQUIRED(1001014048, 400, 1010),
    /** 400 MCP service is not configured to use OAuth */
    OAUTH_NOT_CONFIGURED(1001014049, 400, 1010),
    /** 500 failed to start authorization */
    OAUTH_START_FAILED(1001014050, 500, 1007),
    /** 500 failed to query authorization status */
    OAUTH_STATUS_QUERY_FAILED(1001014051, 500, 1007),
    /** 400 service_id is required */
    OAUTH_SERVICE_ID_REQUIRED(1001014052, 400, 1010),
    /** 400 decision must be authorize or cancel */
    OAUTH_DECISION_INVALID(1001014053, 400, 1000),
    /** 500 failed to verify authorization */
    OAUTH_VERIFY_FAILED(1001014054, 500, 1007),
    /** 409 authorization not completed yet for this MCP service */
    OAUTH_NOT_COMPLETED(1001014055, 409, 1005),
    /** 500 failed to revoke authorization */
    OAUTH_REVOKE_FAILED(1001014056, 500, 1007),
    /** 500 OAuth gate is not configured */
    OAUTH_GATE_NOT_CONFIGURED(1001014057, 500, 1007),
    /** 404 pending authorization not found or already completed */
    OAUTH_PENDING_NOT_FOUND(1001014058, 404, 1003),
    /** 400 pending authorization already resolved (timeout / cancel raced your action) */
    OAUTH_ALREADY_RESOLVED(1001014059, 400, 1000),
    /** 400 workspace mismatch（OAuth 与工具审批决议共用） */
    WORKSPACE_MISMATCH(1001014060, 400, 1000),
    /** 400 user mismatch: only the session owner may resolve this prompt */
    OAUTH_USER_MISMATCH(1001014061, 400, 1000),
    /** 500 failed to resolve MCP authorization */
    OAUTH_RESOLVE_FAILED(1001014062, 500, 1007),

    // ── 工具审批决议 ──

    /** 500 Tool approval gate is not configured */
    APPROVAL_GATE_NOT_CONFIGURED(1001014063, 500, 1007),
    /** 401 authenticated user required to resolve tool approval */
    APPROVAL_AUTH_REQUIRED(1001014064, 401, 1001),
    /** 404 pending approval not found or already completed */
    APPROVAL_PENDING_NOT_FOUND(1001014065, 404, 1003),
    /** 400 pending approval already resolved (timeout / cancel raced your action) */
    APPROVAL_ALREADY_RESOLVED(1001014066, 400, 1000),
    /** 400 user mismatch: only the session owner may resolve this approval */
    APPROVAL_USER_MISMATCH(1001014067, 400, 1000),
    /** 500 failed to resolve tool approval */
    APPROVAL_RESOLVE_FAILED(1001014068, 500, 1007),
    /** 400 modified_args must be a non-null JSON object */
    APPROVAL_MODIFIED_ARGS_INVALID(1001014069, 400, 1000),
    /** 400 decision must be approve or reject */
    APPROVAL_DECISION_INVALID(1001014070, 400, 1000),

    // ── 工具审批策略 ──

    /** 400 tool_name is required */
    TOOL_NAME_REQUIRED(1001014071, 400, 1000),
    /** 400 require_approval or enabled is required */
    TOOL_POLICY_FIELD_REQUIRED(1001014072, 400, 1000),
    /** 404 mcp service not found（审批策略面的小写文案） */
    TOOL_POLICY_SERVICE_NOT_FOUND(1001014073, 404, 1003),
    /** 400 service_id and tool_name are required */
    POLICY_IDS_REQUIRED(1001014074, 400, 1000),
    /** 500 upsert mcp tool policy failed: concurrent patch did not settle */
    POLICY_UPSERT_SETTLE_FAILED(1001014075, 500, 1007),

    /** 400 unknown authType; expected one of: "" (none), api_key, bearer, oauth */
    AUTH_TYPE_INVALID(1001014077, 400, 1010),

    // ── embed 委托面 ──

    /** 400 Invalid request body */
    EMBED_BODY_PARSE_FAILED(1001014076, 400, 1000);


    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    McpCode(int code, int httpStatus, int legacyResponseCode) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    /** 该场景的 HTTP 语义（BizException.of 调用方的标准状态）。 */
    public int httpStatus() {
        return httpStatus;
    }

    /** 映射后的对外响应码。 */
    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
