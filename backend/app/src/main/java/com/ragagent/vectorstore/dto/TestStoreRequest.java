package com.ragagent.vectorstore.dto;

import com.ragagent.retrieval.api.ConnectionConfig;
import jakarta.validation.constraints.NotBlank;

/** {@code POST /api/v1/vector-stores/test} 的请求体。 */
public record TestStoreRequest(
        @NotBlank String engineType,
        ConnectionConfig connectionConfig) {
}
