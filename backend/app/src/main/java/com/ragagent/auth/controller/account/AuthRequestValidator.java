package com.ragagent.auth.controller.account;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.web.JsonBodyErrors;
import com.ragagent.framework.web.RequestFields;

/**
 * Auth 域的请求校验：请求体宽松读（未知字段忽略）、
 * gin 风格 binding 文案（供保留手绑的 refresh / switch-tenant 端点使用）、AppError 工厂。
 */
final class AuthRequestValidator {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    <T> T parseBody(String rawBody, Class<T> type, DomainCode code) {
        if (rawBody == null || rawBody.isBlank()) {
            throw invalidParams(code, JsonBodyErrors.EMPTY_BODY);
        }
        try {
            // Jackson 默认忽略未知字段（与既定绑定语义一致）
            return MAPPER.readValue(rawBody, type);
        } catch (Exception e) {
            throw invalidParams(code, e.getMessage());
        }
    }


    static String bindingError(String field, String tag) {
        return RequestFields.message(field, tag);
    }


    /** 参数校验失败（headline 由业务码渲染，details 为字段级明细）。 */
    static BizException invalidParams(DomainCode code, String details) {
        return new BizException(AppError.of(code, 400).withDetails(details));
    }


}
