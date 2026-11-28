package com.ragagent.vectorstore.dto;

import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import jakarta.validation.constraints.NotBlank;

/** {@code POST /api/v1/vector-stores} 的请求体。 */
public record CreateStoreRequest(
        @NotBlank String name,
        @NotBlank String engineType,
        ConnectionConfig connectionConfig,
        IndexConfig indexConfig) {
}
