package com.ragagent.channel.dto;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * {@code POST /embed-channels/{id}/rotate-sso-secret} 的请求体。
 *
 * <p>{@code graceSeconds} 缺失/null 表示默认过渡期；非整数值仍由原有校验拒绝。</p>
 */
public record SsoSecretRotateRequest(JsonNode graceSeconds) {
}
