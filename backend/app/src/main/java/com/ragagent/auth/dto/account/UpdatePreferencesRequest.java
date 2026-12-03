package com.ragagent.auth.dto.account;

import io.swagger.v3.oas.annotations.media.Schema;
/**
 * PUT /auth/me/preferences 的请求体。
 * 字段为可空：null = 请求未携带该键，保持原值（PATCH 语义）。
 *
 */
public record UpdatePreferencesRequest(
        @Schema(type = "string") Long lastActiveTenantId) {
}
