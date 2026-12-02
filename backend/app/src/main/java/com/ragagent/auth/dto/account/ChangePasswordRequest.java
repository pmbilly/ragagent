package com.ragagent.auth.dto.account;

import jakarta.validation.constraints.NotBlank;

/**
 * POST /auth/change-password 请求体。
 * 两个字段均 required；验证错误消息的 Key 不带 struct 名前缀
 * （匿名载体的 namespace 为空，golden reg-chpw-binding 已锁定）。
 */
public record ChangePasswordRequest(
        @NotBlank(message = "oldPassword: must not be blank") String oldPassword,
        @NotBlank(message = "newPassword: must not be blank") String newPassword) {
}
