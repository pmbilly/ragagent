package com.ragagent.auth.api;

import com.ragagent.framework.error.DomainCode;

/**
 * tenant 域业务码（模块号 002）：成员 / 邀请 / 配置 / 建区 / 区管理。
 *
 * <p>{@code TenantRbacException.Kind} 保留为 service 哨兵；同一 Kind 经 as* 助手
 * 映射到固定业务码（同一 Kind 的哨兵原文跨端点一致），端点专属文案在 controller
 * 分配独立码。对外响应码经集中映射，对外行为保持不变。</p>
 */
public enum TenantCode implements DomainCode {

    /** 409 tenant membership already exists */
    MEMBERSHIP_ALREADY_EXISTS(1001002001, 409, 1005),
    /** 400 invalid tenant role */
    INVALID_TENANT_ROLE(1001002002, 400, 1010),
    /** 403 API keys cannot assign the owner role */
    API_KEY_CANNOT_ASSIGN_OWNER(1001002003, 403, 1002),
    /** 409 cannot demote or remove the last active owner of the workspace */
    LAST_OWNER(1001002004, 409, 1005),
    /** 409 a pending invitation for this user already exists */
    PENDING_INVITATION_EXISTS(1001002005, 409, 1005),
    /** 409 user is already an active member of the workspace */
    ALREADY_MEMBER(1001002006, 409, 1005),
    /** 404 invitation not found */
    INVITATION_NOT_FOUND(1001002007, 404, 1003),
    /** 409 invitation is no longer pending */
    INVITATION_NOT_PENDING(1001002008, 409, 1005),
    /** 409 invitation has expired */
    INVITATION_EXPIRED(1001002009, 409, 1005),
    /** 403 only the invitee can accept or decline this invitation */
    INVITATION_FORBIDDEN(1001002010, 403, 1002),
    /** 400 role must be one of owner/admin/contributor/viewer */
    ROLE_VALUE_INVALID(1001002011, 400, 1010),
    /** 400 user_id is required */
    USER_ID_REQUIRED(1001002012, 400, 1010),
    /** 404 membership not found */
    MEMBERSHIP_NOT_FOUND(1001002013, 404, 1003),
    /** 500 failed to update member role */
    MEMBER_UPDATE_FAILED(1001002014, 500, 1007),
    /** 500 failed to remove member */
    MEMBER_REMOVE_FAILED(1001002015, 500, 1007),
    /** 404 you are not a member of this workspace */
    NOT_MEMBER(1001002016, 404, 1003),
    /** 500 failed to leave workspace */
    LEAVE_FAILED(1001002017, 500, 1007),
    /** 400 workspace id is required */
    WORKSPACE_ID_REQUIRED(1001002018, 400, 1010),
    /** 400 workspace id must be a positive integer */
    WORKSPACE_ID_POSITIVE(1001002019, 400, 1010),
    /** 400 invitation id is required */
    INVITATION_ID_REQUIRED(1001002020, 400, 1010),
    /** 400 invitation id must be a positive integer */
    INVITATION_ID_POSITIVE(1001002021, 400, 1010),
    /** 400 page must be a positive integer */
    PAGE_POSITIVE(1001002022, 400, 1010),
    /** 400 page_size must be between 1 and 100 */
    PAGE_SIZE_RANGE(1001002023, 400, 1010),
    /** 400 invalid request body */
    MEMBER_BIND_INVALID(1001002024, 400, 1010),
    /** 401 caller user id missing from context */
    CALLER_MISSING(1001002025, 401, 1001),
    /** 404 user with this email is not registered; ask them to sign up first */
    USER_NOT_REGISTERED(1001002026, 404, 1003),
    /** 500 failed to create invitation */
    INVITE_CREATE_FAILED(1001002027, 500, 1007),
    /** 500 failed to revoke invitation */
    INVITE_REVOKE_FAILED(1001002028, 500, 1007),
    /** 400 token is required */
    TOKEN_REQUIRED(1001002029, 400, 1010),
    /** 410 invitation link is invalid or has been revoked */
    INVITE_LINK_GONE(1001002030, 410, 1003),
    /** 500 failed to accept invitation */
    INVITE_ACCEPT_FAILED(1001002031, 500, 1007),
    /** 500 member added but default workspace update failed */
    INVITE_DEFAULT_WS_MEMBER(1001002032, 500, 1007),
    /** 500 invitation accepted but default workspace update failed */
    INVITE_DEFAULT_WS_ACCEPT(1001002033, 500, 1007),
    /** 500 failed to create share link */
    SHARE_LINK_FAILED(1001002034, 500, 1007),
    /** 500 failed to add member */
    MEMBER_ADD_FAILED(1001002035, 500, 1007),
    /** 400 unsupported key */
    CONFIG_KEY_UNSUPPORTED(1001002036, 400, 1000),
    /** 405 storage config is managed by /api/v1/storage-backends */
    CONFIG_STORAGE_METHOD(1001002037, 405, 1004),
    /** 403 integration configuration requires admin access */
    CONFIG_ADMIN_REQUIRED(1001002038, 403, 1002),
    /** 400 Workspace is empty */
    CONTEXT_EMPTY(1001002039, 400, 1000),
    /** 400 max_results must be between 1 and 50 */
    CONFIG_MAX_RESULTS(1001002040, 400, 1000),
    /** 400 {0} failed SSRF validation */
    CONFIG_SSRF(1001002041, 400, 1010),
    /** 500 Failed to create chat history knowledge base */
    CONFIG_CHAT_KB_FAILED(1001002042, 500, 1007),
    /** 400 vectorThreshold must be between 0 and 1 */
    CONFIG_VECTOR_THRESHOLD(1001002043, 400, 1000),
    /** 400 keywordThreshold must be between 0 and 1 */
    CONFIG_KEYWORD_THRESHOLD(1001002044, 400, 1000),
    /** 400 rerankThreshold must be between -10 and 10 */
    CONFIG_RERANK_THRESHOLD(1001002045, 400, 1000),
    /** 400 embeddingTopK must be between 0 and 200 */
    CONFIG_EMBEDDING_TOPK(1001002046, 400, 1000),
    /** 400 rerankTopK must be between 0 and 200 */
    CONFIG_RERANK_TOPK(1001002047, 400, 1000),
    /** 400 writeMode must be explicit_only or auto */
    CONFIG_WRITE_MODE(1001002048, 400, 1000),
    /** 400 maxItems must be between 0 and 2000 */
    CONFIG_MAX_ITEMS(1001002049, 400, 1000),
    /** 400 extractDelaySeconds must be between 0 and {0} */
    CONFIG_EXTRACT_DELAY(1001002050, 400, 1000),
    /** 400 extractMinIntervalSeconds must be between 0 and {0} */
    CONFIG_EXTRACT_INTERVAL(1001002051, 400, 1000),
    /** 400 embeddingModelId is too long */
    CONFIG_EMBEDDING_MODEL_LONG(1001002052, 400, 1000),
    /** 400 interestThreshold must be between 1 and {0} */
    CONFIG_INTEREST_THRESHOLD(1001002053, 400, 1000),
    /** 400 extractInstructions must be at most {0} characters */
    CONFIG_EXTRACT_INSTRUCTIONS(1001002054, 400, 1000),
    /** 500 Failed to update workspace web search config */
    CONFIG_WEBSEARCH_UPDATE_FAILED(1001002055, 500, 1007),
    /** 500 Failed to update workspace parser engine config */
    CONFIG_PARSER_UPDATE_FAILED(1001002056, 500, 1007),
    /** 500 Failed to update chat history config */
    CONFIG_CHAT_UPDATE_FAILED(1001002057, 500, 1007),
    /** 500 Failed to update retrieval config */
    CONFIG_RETRIEVAL_UPDATE_FAILED(1001002058, 500, 1007),
    /** 500 Failed to update memory config */
    CONFIG_MEMORY_UPDATE_FAILED(1001002059, 500, 1007),
    /** 401 authentication required */
    CREATE_AUTH_REQUIRED(1001002060, 401, 1001),
    /** 403 self-service workspace creation is disabled; join a workspace by invitation */
    CREATION_DISABLED(1001002061, 403, 2005),
    /** 500 Failed to create workspace */
    CREATE_FAILED(1001002062, 500, 1007),
    /** 500 Failed to finalise workspace ownership */
    CREATE_OWNERSHIP_FAILED(1001002063, 500, 1007),
    /** 500 Failed to finalise default workspace */
    DEFAULT_WS_FAILED(1001002064, 500, 1007),
    /** 429 reached self-service workspace quota; contact an administrator to raise the limit */
    QUOTA_EXCEEDED(1001002065, 429, 1006),
    /** 400 Invalid request parameters */
    CREATE_PARAMS(1001002066, 400, 1010),
    /** 401 Authentication required */
    MANAGE_AUTH_REQUIRED(1001002067, 401, 1001),
    /** 400 name cannot be blank */
    NAME_BLANK(1001002068, 400, 1010),
    /** 500 Failed to update workspace */
    UPDATE_FAILED(1001002069, 500, 1007),
    /** 500 Failed to delete workspace */
    DELETE_FAILED(1001002070, 500, 1007),
    /** 500 Failed to retrieve workspace */
    RETRIEVE_FAILED(1001002071, 500, 1007),
    /** 500 Failed to load workspace */
    MANAGE_LOAD_FAILED(1001002072, 500, 1007),
    /** 400 Invalid request data */
    MANAGE_PARAMS(1001002073, 400, 1010),
    /** 400 Storage bucket name "{0}" is already used by another workspace; choose a different name for data isolation */
    BUCKET_NAME_CONFLICT(1001002074, 400, 1000);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    TenantCode(int code, int httpStatus, int legacyResponseCode) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    /** 该场景的 HTTP 语义。 */
    public int httpStatus() {
        return httpStatus;
    }

    /** 映射后的对外响应码。 */
    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
