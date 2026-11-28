package com.ragagent.model.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** {@code POST /models/ollama/models/download} 的响应；taskId/message 按分支出现。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OllamaDownloadResponse(
        String modelName, double progress, String status, String taskId, String message) {
}
