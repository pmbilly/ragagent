package com.ragagent.auth.dto.account;

import jakarta.validation.constraints.NotBlank;

/**
 * POST /auth/register-by-invite 请求体。
 * 校验：token required；email required,email；username required；password required,min=6。
 */
public record RegisterByInviteRequest(
        @NotBlank(message = "token: must not be blank") String token,
        @NotBlank(message = "email: must not be blank") String email,
        @NotBlank(message = "username: must not be blank") String username,
        @NotBlank(message = "password: must not be blank") String password) {
}
