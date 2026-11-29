package com.ragagent.knowledge.dto.kb;


public record CopyKnowledgeBaseRequest(
        String sourceId,
        String targetId,
        String taskId) {
}
