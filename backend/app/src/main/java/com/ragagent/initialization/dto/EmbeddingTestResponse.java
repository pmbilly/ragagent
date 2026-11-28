package com.ragagent.initialization.dto;

/** Embedding 预检结果：{@code {available, dimension, message}}。 */
public record EmbeddingTestResponse(boolean available, int dimension, String message) {
}
