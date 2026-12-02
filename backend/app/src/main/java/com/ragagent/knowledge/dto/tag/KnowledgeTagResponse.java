package com.ragagent.knowledge.dto.tag;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.domain.KnowledgeTag;
import java.time.OffsetDateTime;

/** 标签视图。 */
public record KnowledgeTagResponse(
        String id,
        long seqId,
        String knowledgeBaseId,
        String name,
        String color,
        int sortOrder,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    public static KnowledgeTagResponse from(KnowledgeTag t) {
        return new KnowledgeTagResponse(
                IdCodec.format(t.getId()),
                t.getSeqId() == null ? 0 : t.getSeqId(),
                IdCodec.format(t.getKnowledgeBaseId()),
                t.getName(),
                t.getColor(),
                t.getSortOrder() == null ? 0 : t.getSortOrder(),
                t.getCreatedAt(),
                t.getUpdatedAt());
    }
}
