package com.ragagent.initialization.dto;

import java.util.List;

/** {@code POST /initialization/extract/fabri-text} 的请求体。 */
public record FabriTextRequest(List<String> tags, String modelId) {
}
