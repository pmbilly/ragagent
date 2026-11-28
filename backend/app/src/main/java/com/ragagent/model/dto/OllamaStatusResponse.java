package com.ragagent.model.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** {@code GET /models/ollama/status} 的响应；version/error 按可用性二选一。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OllamaStatusResponse(boolean available, String baseUrl, String version, String error) {
}
