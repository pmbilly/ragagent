package com.ragagent.auth.api;

import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.ErrorCode;

/**
 * auth 域业务码（模块号 003）：登录 / 注册 / 邀请注册 / 令牌与认证头 / OIDC / 系统管理员用户管理。
 *
 * <p>同场景多抛出点复用一码（如登录口令错误在两处抛同一码）；
 * 密码策略同一文案在注册面（旧码 1010）与管理面（旧码 1000）的历史对外码不同，
 * 按端点分配不同业务码（014/015 注册与邀请面、016/017 管理面）——响应码选择
 * 经 {@code ErrorResponseCodeMapper} 集中映射，对外行为保持不变。</p>
 */
public enum AuthCode implements DomainCode {

    /** 401 登录凭据错误（用户不存在或密码不符，同一文案防枚举）。 */
    LOGIN_INVALID_CREDENTIALS(1001003001, 401, ErrorCode.UNAUTHORIZED.value()),
    /** 401 账号已被禁用。 */
    LOGIN_ACCOUNT_DISABLED(1001003002, 401, ErrorCode.UNAUTHORIZED.value()),
    /** 401 登录令牌签发失败。 */
    LOGIN_TOKEN_GENERATION_FAILED(1001003003, 401, ErrorCode.UNAUTHORIZED.value()),
    /** 400 登录参数不合法（binding 收集）。 */
    LOGIN_PARAMS_INVALID(1001003004, 400, ErrorCode.VALIDATION.value()),
    /** 400 注册参数不合法（binding 收集）。 */
    REGISTER_PARAMS_INVALID(1001003005, 400, ErrorCode.VALIDATION.value()),
    /** 403 注册仅限邀请。 */
    REGISTER_INVITE_ONLY(1001003006, 403, ErrorCode.FORBIDDEN.value()),
    /** 400 注册缺必填字段。 */
    REGISTER_MISSING_FIELDS(1001003007, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 邮箱已被注册。 */
    REGISTER_EMAIL_EXISTS(1001003008, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 用户名已被注册。 */
    REGISTER_USERNAME_EXISTS(1001003009, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 租户供应模式不合法（参数 {0}=模式值）。 */
    REGISTER_PROVISIONING_INVALID(1001003010, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 工作区创建失败。 */
    REGISTER_WORKSPACE_CREATE_FAILED(1001003011, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 用户创建失败。 */
    REGISTER_USER_CREATE_FAILED(1001003012, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 工作区归属收尾失败。 */
    REGISTER_FINALISE_OWNERSHIP_FAILED(1001003013, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 基础密码策略不满足（注册 / 邀请注册面，旧码 1010）。 */
    PASSWORD_POLICY_BASE(1001003014, 400, ErrorCode.VALIDATION.value()),
    /** 400 复杂密码策略不满足（注册 / 邀请注册面，旧码 1010）。 */
    PASSWORD_POLICY_COMPLEX(1001003015, 400, ErrorCode.VALIDATION.value()),
    /** 400 基础密码策略不满足（管理员建号面，旧码 1000）。 */
    ADMIN_PASSWORD_POLICY_BASE(1001003016, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 复杂密码策略不满足（管理员建号面，旧码 1000）。 */
    ADMIN_PASSWORD_POLICY_COMPLEX(1001003017, 400, ErrorCode.BAD_REQUEST.value()),
    /** 403 自动初始化仅限 lite 版。 */
    AUTO_SETUP_NOT_LITE(1001003018, 403, ErrorCode.FORBIDDEN.value()),
    /** 500 自动初始化失败（注册段）。 */
    AUTO_SETUP_FAILED(1001003019, 500, ErrorCode.INTERNAL_SERVER.value()),
    /** 500 自动初始化失败：注册后未找到用户。 */
    AUTO_SETUP_USER_MISSING(1001003020, 500, ErrorCode.INTERNAL_SERVER.value()),
    /** 500 令牌生成失败（邀请注册收尾段）。 */
    TOKEN_GENERATION_FAILED(1001003021, 500, ErrorCode.INTERNAL_SERVER.value()),
    /** 400 邀请查询缺 token。 */
    INVITE_LOOKUP_TOKEN_REQUIRED(1001003022, 400, ErrorCode.VALIDATION.value()),
    /** 400 邀请注册缺必填字段。 */
    INVITE_REGISTER_FIELDS_REQUIRED(1001003023, 400, ErrorCode.VALIDATION.value()),
    /** 409 邀请注册：邮箱已有账号。 */
    INVITE_EMAIL_ALREADY_EXISTS(1001003024, 409, ErrorCode.CONFLICT.value()),
    /** 500 邀请账号收尾失败。 */
    INVITE_FINALISE_FAILED(1001003025, 500, ErrorCode.INTERNAL_SERVER.value()),
    /** 410 邀请链接已失效。 */
    INVITATION_GONE(1001003026, 410, ErrorCode.NOT_FOUND.value()),
    /** 400 缺 Authorization 请求头。 */
    AUTH_HEADER_REQUIRED(1001003027, 400, ErrorCode.VALIDATION.value()),
    /** 400 Authorization 请求头格式不正确。 */
    AUTH_HEADER_FORMAT_INVALID(1001003028, 400, ErrorCode.VALIDATION.value()),
    /** 401 令牌校验失败。 */
    TOKEN_VALIDATION_FAILED(1001003029, 401, ErrorCode.UNAUTHORIZED.value()),
    /** 401 上下文中无用户。 */
    USER_CONTEXT_MISSING(1001003030, 401, ErrorCode.UNAUTHORIZED.value()),
    /** 400 偏好设置更新失败。 */
    PREFERENCES_UPDATE_FAILED(1001003031, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 改密：违反密码策略。 */
    PASSWORD_CHANGE_POLICY_VIOLATION(1001003032, 400, ErrorCode.VALIDATION.value()),
    /** 400 改密：当前密码不正确。 */
    PASSWORD_INVALID_OLD(1001003033, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 改密：新密码与当前密码相同。 */
    PASSWORD_SAME_AS_OLD(1001003034, 400, ErrorCode.VALIDATION.value()),
    /** 400 改密失败（未归类）。 */
    PASSWORD_CHANGE_FAILED(1001003035, 400, ErrorCode.BAD_REQUEST.value()),
    /** 400 刷新令牌请求不合法。 */
    REFRESH_PARAMS_INVALID(1001003036, 400, ErrorCode.VALIDATION.value()),
    /** 401 刷新令牌失败。 */
    TOKEN_REFRESH_FAILED(1001003037, 401, ErrorCode.UNAUTHORIZED.value()),
    /** 500 登出失败。 */
    LOGOUT_FAILED(1001003038, 500, ErrorCode.INTERNAL_SERVER.value()),
    /** 401 未认证。 */
    NOT_AUTHENTICATED(1001003039, 401, ErrorCode.UNAUTHORIZED.value()),
    /** 403 工作区切换失败。 */
    WORKSPACE_SWITCH_FAILED(1001003040, 403, ErrorCode.FORBIDDEN.value()),
    /** 400 OIDC 缺 redirect_uri。 */
    OIDC_REDIRECT_URI_REQUIRED(1001003041, 400, ErrorCode.VALIDATION.value()),
    /** 500 OIDC 回调成功路径不可用。 */
    OIDC_CALLBACK_STATE_INVALID(1001003042, 500, ErrorCode.INTERNAL_SERVER.value()),
    /** 403 OIDC 授权不可用。 */
    OIDC_AUTHORIZATION_UNAVAILABLE(1001003043, 403, ErrorCode.FORBIDDEN.value()),
    /** 400 不能撤销自己的系统管理员权限。 */
    ADMIN_SELF_REVOKE_DENIED(1001003044, 400, ErrorCode.BAD_REQUEST.value()),
    /** 404 用户不存在（管理员面）。 */
    ADMIN_USER_NOT_FOUND(1001003045, 404, ErrorCode.NOT_FOUND.value()),
    /** 400 不能撤销最后一名系统管理员。 */
    ADMIN_LAST_ADMIN_REVOKE_DENIED(1001003046, 400, ErrorCode.BAD_REQUEST.value()),
    /** 409 邮箱与用户名指向冲突的已有身份。 */
    ADMIN_IDENTITY_CONFLICT(1001003047, 409, ErrorCode.CONFLICT.value()),
    /** 400 切换工作区请求不合法。 */
    WORKSPACE_SWITCH_PARAMS_INVALID(1001003048, 400, ErrorCode.VALIDATION.value()),
    /** 400 expiresAtUnix must be in the future */
    AUTH_KEY_EXPIRY_FUTURE(1001003049, 400, 1010),
    /** 500 Failed to create API key */
    AUTH_KEY_CREATE_FAILED(1001003050, 500, 1007),
    /** 404 API key not found */
    AUTH_KEY_NOT_FOUND(1001003051, 404, 1003),
    /** 400 Invalid workspace ID */
    AUTH_KEY_INVALID_WORKSPACE(1001003052, 400, 1000),
    /** 400 Invalid API key ID */
    AUTH_KEY_INVALID_ID(1001003053, 400, 1000),
    /** 400 Invalid request data */
    AUTH_KEY_PARAMS_INVALID(1001003054, 400, 1010),
    /** 400 name is required */
    AUTH_KEY_NAME_REQUIRED(1001003055, 400, 1010),
    /** 400 capabilities are required for scoped API keys */
    AUTH_KEY_CAPABILITIES_REQUIRED(1001003056, 400, 1010),
    /** 400 capabilities contains an unknown capability */
    AUTH_KEY_CAPABILITY_UNKNOWN(1001003057, 400, 1010),
    /** 400 knowledgeBaseIds contains an unknown knowledge base */
    AUTH_KEY_KB_UNKNOWN(1001003058, 400, 1010),
    /** 403 knowledgeBaseIds contains a knowledge base outside this workspace */
    AUTH_KEY_KB_OUTSIDE(1001003059, 403, 1002),
    /** 400 mode must be tenant, direct_header, or signed_token */
    AUTH_PRINCIPAL_MODE_INVALID(1001003060, 400, 1010),
    /** 400 hmac_secret is required for signed_token mode */
    AUTH_PRINCIPAL_HMAC_REQUIRED(1001003061, 400, 1010),
    /** 400 signed_token mode is required */
    AUTH_PRINCIPAL_MODE_REQUIRED(1001003062, 400, 1010),
    /** 400 expires_in_seconds must be between 1 and 3600 */
    AUTH_PRINCIPAL_EXPIRY_RANGE(1001003063, 400, 1010),
    /** 500 Failed to create API principal test token */
    AUTH_PRINCIPAL_TEST_FAILED(1001003064, 500, 1007),
    /** 400 external_user_id is invalid */
    AUTH_PRINCIPAL_EXT_USER_INVALID(1001003065, 400, 1010),
    /** 500 Failed to load workspace */
    AUTH_PRINCIPAL_WS_LOAD_FAILED(1001003066, 500, 1007),
    /** 400 Invalid request data */
    AUTH_PRINCIPAL_PARAMS_INVALID(1001003067, 400, 1010),
    // ── 过滤器/认证链直写面（B13b） ──

    /** 400 invalid request path */
    INVALID_REQUEST_PATH(1001003068, 400, 1000),
    /** 401 Unauthorized: missing authentication */
    MISSING_AUTHENTICATION(1001003069, 401, 1001),
    /** 401 Unauthorized: invalid or expired token */
    INVALID_OR_EXPIRED_TOKEN(1001003070, 401, 1001),
    /** 401 Unauthorized: invalid API key */
    INVALID_API_KEY(1001003071, 401, 1001),
    /** 401 Unauthorized: invalid API key scope */
    INVALID_API_KEY_SCOPE(1001003072, 401, 1001),
    /** 409 Workspace required: platform API keys must send X-Tenant-ID */
    API_KEY_WORKSPACE_REQUIRED(1001003073, 409, 1005),
    /** 400 Invalid X-Tenant-ID header */
    INVALID_TENANT_HEADER(1001003074, 400, 1000),
    /** 403 Forbidden: workspace API key cannot switch workspaces */
    API_KEY_WORKSPACE_SWITCH(1001003075, 403, 1002),
    /** 401 Unauthorized: invalid workspace */
    INVALID_WORKSPACE(1001003076, 401, 1001),
    /** 403 Forbidden: not a member of the target workspace */
    NOT_A_MEMBER(1001003077, 403, 1002),
    /** 403 Forbidden: insufficient permissions to access target workspace */
    TARGET_WORKSPACE_FORBIDDEN(1001003078, 403, 1002),
    /** 400 Invalid target workspace ID */
    INVALID_TARGET_WORKSPACE(1001003079, 400, 1000),
    /** 409 Workspace required */
    WORKSPACE_REQUIRED(1001003080, 409, 1005),
    /** 403 Forbidden: API key scope does not allow this operation */
    API_KEY_SCOPE_OPERATION(1001003081, 403, 1002),
    /** 403 Forbidden: API keys cannot access this endpoint */
    API_KEY_ENDPOINT_DENIED(1001003082, 403, 1002),
    /** 401 Unauthorized: missing external user id header */
    MISSING_EXTERNAL_USER_ID(1001003083, 401, 1001),
    /** 401 Unauthorized: invalid external user id */
    INVALID_EXTERNAL_USER_ID(1001003084, 401, 1001),
    /** 401 Unauthorized: invalid external user token */
    INVALID_EXTERNAL_USER_TOKEN(1001003085, 401, 1001);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    AuthCode(int code, int httpStatus, int legacyResponseCode) {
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
