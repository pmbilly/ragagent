package com.ragagent.customer.dto;

/**
 * 宿主平台级注销请求体：按标识定位本 issuer 的自然人并删除其全部租户数据。
 *
 * @param kind          host_sso / phone / email
 * @param identifier    标识明文（host_sso 为宿主 sub；phone 为号码本体，不含区号）
 * @param countryCode   手机号区号（kind=phone 必填，如 86 / 1 / 852）
 * @param reason        可选注销原因（审计与留痕）
 */
public record PassportDeleteRequest(String kind, String identifier, String countryCode, String reason) {
}
