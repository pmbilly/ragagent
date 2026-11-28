package com.ragagent.framework.web.error;

/**
 * 存量（非 {@code @ApiResult}）路由的错误信封：{@code {"error":{code,message,details}}}。
 */
public record ErrorEnvelope(ErrorBody error) {

    /** details 可为 null（可空字段显式输出）。 */
    public record ErrorBody(int code, String message, Object details) {
    }

    public static ErrorEnvelope of(int code, String message, Object details) {
        return new ErrorEnvelope(new ErrorBody(code, message, details));
    }
}
