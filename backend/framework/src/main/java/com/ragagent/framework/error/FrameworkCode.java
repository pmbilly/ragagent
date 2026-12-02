package com.ragagent.framework.error;

/**
 * framework 通用业务码（模块号 001）：HTTP 传输语义族的业务化表达。
 *
 * <p>序号 001-011 覆盖 HTTP 传输语义通用族（400/401/403/404/405/409/429/500/503/超时/校验），
 * 业务码即对外响应码；Bean Validation
 * 专用约束码（012 起）随参数校验本地化扩充。</p>
 */
public enum FrameworkCode implements DomainCode {

    /** 400 请求不合法。 */
    BAD_REQUEST(1001001001),
    /** 401 未认证。 */
    UNAUTHORIZED(1001001002),
    /** 403 无权限。 */
    FORBIDDEN(1001001003),
    /** 404 资源不存在。 */
    NOT_FOUND(1001001004),
    /** 405 方法不允许。 */
    METHOD_NOT_ALLOWED(1001001005),
    /** 409 冲突。 */
    CONFLICT(1001001006),
    /** 429 请求过多。 */
    TOO_MANY_REQUESTS(1001001007),
    /** 500 内部错误。 */
    INTERNAL_SERVER(1001001008),
    /** 503 服务不可用。 */
    SERVICE_UNAVAILABLE(1001001009),
    /** 超时。 */
    TIMEOUT(1001001010),
    /** 400 参数校验失败（400 信封 headline；对外码与旧 handler 一致取 1000）。 */
    VALIDATION(1001001011),
    /** 请求体为空（@NonNullBody 拦截 / 空体解析）。 */
    REQUEST_BODY_EMPTY(1001001012),
    /** 请求体不是合法 JSON（Jackson 解析失败；原文进日志）。 */
    REQUEST_BODY_MALFORMED(1001001013),
    /** 缺少必填查询参数（details 参数 {0}=参数名）。 */
    MISSING_REQUEST_PARAM(1001001014),
    /** 校验：必填字段为空（行格式字段名在 details 前缀）。 */
    FIELD_REQUIRED(1001001015),
    /** 校验：字段类型不正确。 */
    FIELD_TYPE_MISMATCH(1001001016),
    /** 校验：小于下限（参数 {0}=下限）。 */
    FIELD_MIN_VALUE(1001001017),
    /** 校验：大于上限（参数 {0}=上限）。 */
    FIELD_MAX_VALUE(1001001018),
    /** 校验：长度超出区间（参数 {0}/{1}=下限/上限）。 */
    FIELD_SIZE_RANGE(1001001019),
    /** 校验：不匹配正则。 */
    FIELD_PATTERN_MISMATCH(1001001020),
    /** 校验：其他未归类约束。 */
    FIELD_INVALID(1001001021),
    /** 分页参数不合法（专用 headline，契约与通用 400 区分）。 */
    PAGINATION_INVALID(1001001022),
    /** URL 拉取失败：上游返回 HTTP {0}。 */
    URL_FETCH_FAILED(1001001023),
    /** URL 拉取失败：连接级异常（原文进日志）。 */
    URL_FETCH_UNREACHABLE(1001001024),
    /** 文件大小超过上限（参数 {0}=上限 MB）。 */
    FILE_SIZE_LIMIT_EXCEEDED(1001001025),
    /** JSON 请求体为空（Jackson 空输入；en-US 文案与线上金片逐字一致）。 */
    JSON_EMPTY_BODY(1001001026),
    /** JSON 请求体必须是对象。 */
    JSON_EXPECTED_OBJECT(1001001027),
    /** API 密钥 scope 不允许访问其中一个或多个知识库。 */
    API_KEY_SCOPE_KB_DENIED(1001001028),
    /** API 密钥 scope 不允许在无已验证知识库时传 knowledge_ids。 */
    API_KEY_SCOPE_KB_REQUIRED(1001001029),
    /** API 密钥 scope 不允许在无已验证知识库时传 tag_ids。 */
    API_KEY_SCOPE_TAG_REQUIRED(1001001030),
    /** HTTP/外部协议传入的 ID 不是合法正整数（参数 {0}=字段名）。 */
    INVALID_ID(1001001031);

    private final int code;

    FrameworkCode(int code) {
        this.code = code;
    }

    @Override
    public int code() {
        return code;
    }

}
