package com.ragagent.channel.dto;

/**
 * 客户自助注销请求体（挂件身份位预留）。
 *
 * @param reason 可选注销原因（审计与留痕）
 */
public record EmbedPassportDeleteRequest(String reason) {
}
