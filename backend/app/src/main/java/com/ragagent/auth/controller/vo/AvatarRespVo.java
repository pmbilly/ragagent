package com.ragagent.auth.controller.vo;

/**
 * {@code PUT /api/admin/v1/auth/me/avatar} 的响应：当前用户的新头像 URL。
 *
 * <p>空串表示已清除；URL 指向公开读头像地址，前端直接作为 {@code <img src>} 使用。</p>
 */
public record AvatarRespVo(String avatar) {
}
