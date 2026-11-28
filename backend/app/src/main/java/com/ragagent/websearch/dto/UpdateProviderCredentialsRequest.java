package com.ragagent.websearch.dto;

/**
 * {@code PUT /api/v1/web-search-providers/{id}/credentials} 的请求体。
 *
 * <p>{@code apiKey} 缺失或为 null 表示查询配置状态，不是清空。</p>
 */
public record UpdateProviderCredentialsRequest(String apiKey) {
}
