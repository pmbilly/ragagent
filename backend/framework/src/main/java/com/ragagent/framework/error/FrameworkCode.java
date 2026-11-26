package com.ragagent.framework.error;

/**
 * framework 通用业务码（模块号 001）：HTTP 传输语义族的业务化表达。
 *
 * <p>序号 001-011 与全局 {@link ErrorCode} 通用段 1000-1010 一一对应，
 * 对外响应码经 {@link ErrorResponseCodeMapper} 集中映射；Bean Validation
 * 专用约束码（012 起）随参数校验本地化扩充。</p>
 */
public enum FrameworkCode implements DomainCode {

    /** 400 请求不合法。 */
    BAD_REQUEST(1001001001, ErrorCode.BAD_REQUEST.value()),
    /** 401 未认证。 */
    UNAUTHORIZED(1001001002, ErrorCode.UNAUTHORIZED.value()),
    /** 403 无权限。 */
    FORBIDDEN(1001001003, ErrorCode.FORBIDDEN.value()),
    /** 404 资源不存在。 */
    NOT_FOUND(1001001004, ErrorCode.NOT_FOUND.value()),
    /** 405 方法不允许。 */
    METHOD_NOT_ALLOWED(1001001005, ErrorCode.METHOD_NOT_ALLOWED.value()),
    /** 409 冲突。 */
    CONFLICT(1001001006, ErrorCode.CONFLICT.value()),
    /** 429 请求过多。 */
    TOO_MANY_REQUESTS(1001001007, ErrorCode.TOO_MANY_REQUESTS.value()),
    /** 500 内部错误。 */
    INTERNAL_SERVER(1001001008, ErrorCode.INTERNAL_SERVER.value()),
    /** 503 服务不可用。 */
    SERVICE_UNAVAILABLE(1001001009, ErrorCode.SERVICE_UNAVAILABLE.value()),
    /** 超时。 */
    TIMEOUT(1001001010, ErrorCode.TIMEOUT.value()),
    /** 400 参数校验失败（400 信封 headline；对外码与旧 handler 一致取 1000）。 */
    VALIDATION(1001001011, ErrorCode.BAD_REQUEST.value()),
    /** 请求体为空（@NonNullBody 拦截 / 空体解析）。 */
    REQUEST_BODY_EMPTY(1001001012, ErrorCode.BAD_REQUEST.value()),
    /** 请求体不是合法 JSON（Jackson 解析失败；原文进日志）。 */
    REQUEST_BODY_MALFORMED(1001001013, ErrorCode.BAD_REQUEST.value()),
    /** 缺少必填查询参数（details 参数 {0}=参数名）。 */
    MISSING_REQUEST_PARAM(1001001014, ErrorCode.BAD_REQUEST.value()),
    /** 校验：必填字段为空（行格式字段名在 details 前缀）。 */
    FIELD_REQUIRED(1001001015, ErrorCode.VALIDATION.value()),
    /** 校验：字段类型不正确。 */
    FIELD_TYPE_MISMATCH(1001001016, ErrorCode.VALIDATION.value()),
    /** 校验：小于下限（参数 {0}=下限）。 */
    FIELD_MIN_VALUE(1001001017, ErrorCode.VALIDATION.value()),
    /** 校验：大于上限（参数 {0}=上限）。 */
    FIELD_MAX_VALUE(1001001018, ErrorCode.VALIDATION.value()),
    /** 校验：长度超出区间（参数 {0}/{1}=下限/上限）。 */
    FIELD_SIZE_RANGE(1001001019, ErrorCode.VALIDATION.value()),
    /** 校验：不匹配正则。 */
    FIELD_PATTERN_MISMATCH(1001001020, ErrorCode.VALIDATION.value()),
    /** 校验：其他未归类约束。 */
    FIELD_INVALID(1001001021, ErrorCode.VALIDATION.value()),
    /** 分页参数不合法（专用 headline，契约与通用 400 区分）。 */
    PAGINATION_INVALID(1001001022, ErrorCode.BAD_REQUEST.value()),
    /** URL 拉取失败：上游返回 HTTP {0}。 */
    URL_FETCH_FAILED(1001001023, ErrorCode.BAD_REQUEST.value()),
    /** URL 拉取失败：连接级异常（原文进日志）。 */
    URL_FETCH_UNREACHABLE(1001001024, ErrorCode.BAD_REQUEST.value()),
    /** 文件大小超过上限（参数 {0}=上限 MB）。 */
    FILE_SIZE_LIMIT_EXCEEDED(1001001025, ErrorCode.BAD_REQUEST.value()),
    /** JSON 请求体为空（Jackson 空输入；en-US 文案与线上金片逐字一致）。 */
    JSON_EMPTY_BODY(1001001026, ErrorCode.BAD_REQUEST.value()),
    /** JSON 请求体必须是对象。 */
    JSON_EXPECTED_OBJECT(1001001027, ErrorCode.BAD_REQUEST.value()),
    /** API 密钥 scope 不允许访问其中一个或多个知识库。 */
    API_KEY_SCOPE_KB_DENIED(1001001028, ErrorCode.FORBIDDEN.value()),
    /** API 密钥 scope 不允许在无已验证知识库时传 knowledge_ids。 */
    API_KEY_SCOPE_KB_REQUIRED(1001001029, ErrorCode.FORBIDDEN.value()),
    /** API 密钥 scope 不允许在无已验证知识库时传 tag_ids。 */
    API_KEY_SCOPE_TAG_REQUIRED(1001001030, ErrorCode.FORBIDDEN.value());

    private final int code;
    private final int legacyResponseCode;

    FrameworkCode(int code, int legacyResponseCode) {
        this.code = code;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    /** 映射后的对外响应码（响应码策略切换时随映射表一并调整）。 */
    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
