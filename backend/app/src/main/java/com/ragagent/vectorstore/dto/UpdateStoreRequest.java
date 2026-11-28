package com.ragagent.vectorstore.dto;

import jakarta.validation.constraints.NotBlank;

/** {@code PUT /api/v1/vector-stores/{id}} 的请求体（只开 name）。 */
public record UpdateStoreRequest(@NotBlank String name) {
}
