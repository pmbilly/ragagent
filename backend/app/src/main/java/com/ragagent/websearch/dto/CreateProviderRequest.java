package com.ragagent.websearch.dto;

import com.ragagent.websearch.config.WebSearchProviderParams;
import jakarta.validation.constraints.NotBlank;

/** {@code POST /api/v1/web-search-providers} 的请求体。 */
public record CreateProviderRequest(
        @NotBlank String name,
        @NotBlank String provider,
        String description,
        WebSearchProviderParams parameters,
        Boolean isDefault) {
}
