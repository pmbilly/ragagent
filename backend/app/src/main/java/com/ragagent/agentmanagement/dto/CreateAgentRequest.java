package com.ragagent.agentmanagement.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;

/** {@code POST /api/v1/agents} 的请求体；{@code config} 是 agent 装配的动态 JSON。 */
public record CreateAgentRequest(
        @NotBlank String name,
        String description,
        String avatar,
        JsonNode config) {
}
