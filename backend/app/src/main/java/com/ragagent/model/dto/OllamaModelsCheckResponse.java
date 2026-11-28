package com.ragagent.model.dto;

import java.util.Map;

/** {@code POST /models/ollama/models/check} 的响应：模型名 → 可用性（字母序）。 */
public record OllamaModelsCheckResponse(Map<String, Boolean> models) {
}
