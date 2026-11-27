package com.ragagent.knowledge.dto.kb;
import jakarta.validation.constraints.NotBlank;


public record CopyKnowledgeBaseRequest(
        @NotBlank(message = "sourceId: must not be blank")
        String sourceId,
        String targetId,
        String taskId) {
}
