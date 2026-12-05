package com.ragagent.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 认证域私钥材料（非会话签名）。
 *
 * <p>会话令牌已由 Sa-Token 管理，不需要本配置；这里只承载 OIDC state 的
 * HMAC 密钥：{@code RAGAGENT_AUTH_OIDC_STATE_SECRET} → {@code ragagent.auth.oidc-state-secret}。
 * 未配置时由 {@code OidcStateCodec} 在进程内随机 32 字节兜底（state 只有 10 分钟寿命，
 * 重启后未完成的 OIDC 登录会失效——与改前 JWT_SECRET 未配置时的行为同款）。</p>
 */
@ConfigurationProperties(prefix = "ragagent.auth")
public record AuthSecretProperties(String oidcStateSecret) {
}
