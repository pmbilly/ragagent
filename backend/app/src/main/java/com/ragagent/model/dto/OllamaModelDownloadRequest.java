package com.ragagent.model.dto;

/** {@code POST /api/v1/models/ollama/models/download} 的请求体。 */
public record OllamaModelDownloadRequest(String modelName) {
}
