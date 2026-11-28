package com.ragagent.websearch.dto;

import com.ragagent.websearch.config.WebSearchProviderParams;
/** {@code PUT /api/v1/web-search-providers/{id}} 的请求体（无 required 字段）。 */
public record UpdateProviderRequest(
        String name,
        String description,
        WebSearchProviderParams parameters,
        Boolean isDefault) {
}
