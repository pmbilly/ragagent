package com.ragagent.initialization.dto;

import java.util.List;

/** {@code POST /initialization/extract/text-relation} 的请求体。 */
public record TextRelationRequest(String text, List<String> tags, String modelId) {
}
