package com.ragagent.auth.dto.account;

/** {@code POST /api/v1/auth/refresh} 的请求体；缺失/空 token 的文案仍由 controller 保留。 */
public record RefreshTokenRequest(String refreshToken) {
}
