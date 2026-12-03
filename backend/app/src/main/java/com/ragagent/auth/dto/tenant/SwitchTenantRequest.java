package com.ragagent.auth.dto.tenant;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.ragagent.framework.web.StrictStringDeserializer;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * {@code POST /api/v1/auth/switch-tenant} 的请求体。
 *
 * <p>{@code refreshToken} 兼容历史线格式 {@code refresh_token}；非字符串值按类型错误拒绝，
 * 不再静默忽略。</p>
 */
public record SwitchTenantRequest(
        @Schema(type = "string") Long tenantId,
        @JsonAlias("refresh_token")
        @JsonDeserialize(using = StrictStringDeserializer.class)
        String refreshToken) {
}
