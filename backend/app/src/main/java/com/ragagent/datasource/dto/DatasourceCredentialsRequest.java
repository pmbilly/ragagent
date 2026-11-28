package com.ragagent.datasource.dto;

import java.util.Map;

/** {@code PUT /api/v1/datasource/{id}/credentials} 的请求体：整张凭据 map 替换。 */
public record DatasourceCredentialsRequest(Map<String, Object> credentials) {
}
