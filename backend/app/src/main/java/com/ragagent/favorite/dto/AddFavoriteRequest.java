package com.ragagent.favorite.dto;

/**
 * {@code POST /api/v1/user/favorites} 的请求体。
 *
 * <p>字段级校验保留在 service（类型白名单、id 必填），错误码与文案不变。</p>
 */
public record AddFavoriteRequest(String type, String id) {
}
