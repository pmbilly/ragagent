package com.ragagent.initialization.dto;

import java.util.Map;

/**
 * 未保存模型的连通性预检请求（remote / embedding / rerank / asr 共用）。
 *
 * <p>{@code customHeaders} / {@code extraConfig} 是提供商动态配置，保留 Map。</p>
 */
public record ModelTestRequest(
        String source,
        String modelName,
        String baseUrl,
        String apiKey,
        String provider,
        String interfaceType,
        int dimension,
        boolean supportsDimensionOverride,
        Map<String, String> customHeaders,
        Map<String, String> extraConfig,
        String appSecret,
        String modelId) {

    public ModelTestRequest {
        source = source == null ? "" : source;
        modelName = modelName == null ? "" : modelName;
        baseUrl = baseUrl == null ? "" : baseUrl;
        apiKey = apiKey == null ? "" : apiKey;
        provider = provider == null ? "" : provider;
        interfaceType = interfaceType == null ? "" : interfaceType;
        appSecret = appSecret == null ? "" : appSecret;
        modelId = modelId == null ? "" : modelId;
    }
}
