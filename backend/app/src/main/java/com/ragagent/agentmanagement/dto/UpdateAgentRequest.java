package com.ragagent.agentmanagement.dto;

import com.fasterxml.jackson.databind.JsonNode;

/** {@code PUT /api/v1/agents/{id}} 的请求体；name 的必填语义由 service 保持（错误码不变）。 */
public record UpdateAgentRequest(
        String name,
        String description,
        String avatar,
        JsonNode config) {
}
