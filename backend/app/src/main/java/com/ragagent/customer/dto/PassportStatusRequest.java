package com.ragagent.customer.dto;

/**
 * 平台风控：启停护照请求体。
 *
 * @param status 仅 active / disabled
 * @param reason 可选停用原因（审计与留痕展示）
 */
public record PassportStatusRequest(String status, String reason) {
}
