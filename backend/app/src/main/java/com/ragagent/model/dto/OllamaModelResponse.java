package com.ragagent.model.dto;

/** Ollama 本地模型行。 */
public record OllamaModelResponse(String name, long size, String digest, String modifiedAt) {
}
