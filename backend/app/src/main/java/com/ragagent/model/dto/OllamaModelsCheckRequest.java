package com.ragagent.model.dto;

import java.util.List;

/** {@code POST /api/v1/models/ollama/models/check} 的请求体。 */
public record OllamaModelsCheckRequest(List<String> models) {
}
