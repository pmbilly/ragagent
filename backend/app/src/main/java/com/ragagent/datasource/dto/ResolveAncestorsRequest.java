package com.ragagent.datasource.dto;

import java.util.List;

/** {@code POST /api/v1/datasource/{id}/resource-ancestors} 的请求体；resourceIds 可缺。 */
public record ResolveAncestorsRequest(List<String> resourceIds) {
}
