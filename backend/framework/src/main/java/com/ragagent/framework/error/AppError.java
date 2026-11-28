package com.ragagent.framework.error;

import java.util.List;

/**
 * 全局错误响应形态：
 * {"success": false, "error": {"code": N, "message": "...", "details": ...}}
 * 注意 details 即使为 null 也输出，故此处用 ALWAYS。
 *
 * <p>{@link #of(DomainCode, int, Object...)} 携带十位业务码 + 文案参数：
 * {@link #code()} 与 {@link #businessCode()} 同为该业务码；
 * 文案由渲染边界按 {@code code_<业务码>} + 参数渲染，构造期不预翻译。</p>
 */
public record AppError(int code, String message, Object details, int httpCode,
                       Integer businessCode, List<Object> messageArgs) {

    public AppError {
        messageArgs = messageArgs == null ? null : List.copyOf(messageArgs);
    }

    /**
     * 新工厂：业务码 + HTTP 语义 + 文案参数。
     * {@link #code()} 与 {@link #businessCode()} 均为该业务码；
     * 文案由渲染边界按 {@code code_<业务码>} + 参数渲染，构造期不预翻译。
     */
    public static AppError of(DomainCode domainCode, int httpStatus, Object... args) {
        return new AppError(domainCode.code(),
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

    /** 业务码是否在册。 */
    public boolean hasBusinessCode() {
        return businessCode != null;
    }

    /** 文案 key（确定性派生）；无业务码时返回 null。 */
    public String messageKey() {
        return businessCode == null ? null : "code_" + businessCode;
    }
}
