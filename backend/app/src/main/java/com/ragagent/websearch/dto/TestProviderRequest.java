package com.ragagent.websearch.dto;

import com.ragagent.websearch.config.WebSearchProviderParams;
import jakarta.validation.constraints.NotBlank;

/** {@code POST /api/v1/web-search-providers/test} 的请求体。 */
public record TestProviderRequest(
        @NotBlank String provider,
        WebSearchProviderParams parameters) {
}
