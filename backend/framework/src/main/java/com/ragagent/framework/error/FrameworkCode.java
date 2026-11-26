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
    /** 400 参数校验失败（400 信封 headline）。 */
    VALIDATION(1001001011, ErrorCode.VALIDATION.value());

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
