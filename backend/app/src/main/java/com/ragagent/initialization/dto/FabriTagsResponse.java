package com.ragagent.initialization.dto;

import java.util.List;

/** {@code POST /initialization/extract/fabri-tag} 的响应。 */
public record FabriTagsResponse(List<String> tags) {
}
