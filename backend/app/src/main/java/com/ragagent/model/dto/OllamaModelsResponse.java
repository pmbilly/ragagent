package com.ragagent.model.dto;

import java.util.List;

/** {@code GET /models/ollama/models} 的响应。 */
public record OllamaModelsResponse(List<OllamaModelResponse> models) {
}
