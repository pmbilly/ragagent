package com.ragagent.datasource.dto;

import java.util.Map;

/** {@code POST /api/v1/datasource/validate-credentials} 的请求体。 */
public record ValidateCredentialsRequest(String type, Map<String, Object> credentials) {
}
