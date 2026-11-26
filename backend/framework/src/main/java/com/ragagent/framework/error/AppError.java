package com.ragagent.framework.error;

import java.util.List;

/**
 * 全局错误响应形态：
 * {"success": false, "error": {"code": N, "message": "...", "details": ...}}
 * 注意 details 即使为 null 也输出，故此处用 ALWAYS。
 *
 * <p>双轨：现有工厂（badRequest/notFound/…）只有最终文案；
 * 新工厂 {@link #of(DomainCode, int, Object...)} 携带十位业务码 + 文案参数，
 * {@link #code()} 字段存对外响应码（集中映射见 {@link ErrorResponseCodeMapper}），
 * 业务码单独保存在 {@link #businessCode()}——
 * 既有写出路径因此无需改动即可保持响应码不变。</p>
 */
public record AppError(int code, String message, Object details, int httpCode,
                       Integer businessCode, List<Object> messageArgs) {

    public AppError {
        messageArgs = messageArgs == null ? null : List.copyOf(messageArgs);
    }

    /** 旧四参构造：兼容存量调用点（等价于无业务码的纯文案错误）。 */
    public AppError(int code, String message, Object details, int httpCode) {
        this(code, message, details, httpCode, null, null);
    }    public static AppError badRequest(String message) {
        return new AppError(ErrorCode.BAD_REQUEST.value(), message, null, 400);
    }

    public static AppError unauthorized(String message) {
        return new AppError(ErrorCode.UNAUTHORIZED.value(), message, null, 401);
    }

    public static AppError forbidden(String message) {
        return new AppError(ErrorCode.FORBIDDEN.value(), message, null, 403);
    }

    public static AppError notFound(String message) {
        return new AppError(ErrorCode.NOT_FOUND.value(), message, null, 404);
    }

    public static AppError conflict(String message) {
        return new AppError(ErrorCode.CONFLICT.value(), message, null, 409);
    }

    public static AppError tooManyRequests(String message) {
        return new AppError(ErrorCode.TOO_MANY_REQUESTS.value(),
                message == null || message.isBlank() ? "too many requests" : message, null, 429);
    }

    public static AppError internal(String message) {
        return new AppError(ErrorCode.INTERNAL_SERVER.value(),
                message == null || message.isBlank() ? "服务器内部错误" : message, null, 500);
    }

    public static AppError serviceUnavailable(String message) {
        return new AppError(ErrorCode.SERVICE_UNAVAILABLE.value(),
                message == null || message.isBlank() ? "服务暂时不可用" : message, null, 503);
    }

    public static AppError validation(String message) {
        return new AppError(ErrorCode.VALIDATION.value(), message, null, 400);
    }

    /**
     * 按 HTTP 状态造错（只有状态、没有业务码的场合：控制器私有的纯字符串错误改走全局处理器时）。
     * 码值取 {@link ErrorCode} 通用段 —— 与 GlobalExceptionHandler 的分派口径一致。
     */
    public static AppError ofHttpStatus(int httpStatus, String message) {
        return new AppError(ErrorResponseCodeMapper.legacyCodeOf(0, httpStatus), message, null, httpStatus);
    }

    /**
     * 新工厂：业务码 + HTTP 语义 + 文案参数。
     * {@link #code()} 存集中映射后的对外响应码；业务码保存在 {@link #businessCode()}；
     * 文案由渲染边界按 {@code code_<业务码>} + 参数渲染，构造期不预翻译。
     */
    public static AppError of(DomainCode domainCode, int httpStatus, Object... args) {
        return new AppError(ErrorResponseCodeMapper.legacyCodeOf(domainCode, httpStatus),
                domainCode.messageKey(), null, httpStatus, domainCode.code(),
                args == null || args.length == 0 ? null : List.of(args));
    }

    public AppError withDetails(Object details) {
        return new AppError(code, message, details, httpCode, businessCode, messageArgs);
    }

    /** 渲染边界专用：把占位 message 换成已按请求语言渲染的文案，其余字段不动。 */
    public AppError withRenderedMessage(String rendered) {
        return new AppError(code, rendered, details, httpCode, businessCode, messageArgs);
    }

    /** 业务码是否在册（决定错误出口走本地化渲染还是旧文案直通）。 */
    public boolean hasBusinessCode() {
        return businessCode != null;
    }

    /** 文案 key（确定性派生）；无业务码时返回 null。 */
    public String messageKey() {
        return businessCode == null ? null : "code_" + businessCode;
    }
}
