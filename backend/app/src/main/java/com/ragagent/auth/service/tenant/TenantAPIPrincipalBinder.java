package com.ragagent.auth.service.tenant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.dto.tenant.APIPrincipalDtos.APIPrincipalConfigRequest;
import com.ragagent.auth.dto.tenant.APIPrincipalDtos.APIPrincipalTestTokenRequest;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.web.JsonBodyErrors;

/** api-principal 请求的兼容绑定器（保留旧 400 文案：空体/解析器原文）。 */
public final class TenantAPIPrincipalBinder {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private TenantAPIPrincipalBinder() {
    }

    public static APIPrincipalConfigRequest bindConfig(String rawBody) {
        return bind(rawBody, APIPrincipalConfigRequest.class);
    }

    public static APIPrincipalTestTokenRequest bindTestToken(String rawBody) {
        return bind(rawBody, APIPrincipalTestTokenRequest.class);
    }

    private static <T> T bind(String rawBody, Class<T> type) {
        if (rawBody == null || rawBody.isEmpty()) {
            throw new BizException(AppError.of(AuthCode.AUTH_PRINCIPAL_PARAMS_INVALID, 400)
                    .withDetails(JsonBodyErrors.EMPTY_BODY));
        }
        try {
            return MAPPER.readValue(rawBody, type);
        } catch (Exception e) {
            throw new BizException(AppError.of(AuthCode.AUTH_PRINCIPAL_PARAMS_INVALID, 400)
                    .withDetails(e.getMessage()));
        }
    }
}
