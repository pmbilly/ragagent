package com.ragagent.knowledge.adapter;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.api.kb.KnowledgePageView;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.service.document.DocumentQueryService;
import com.ragagent.knowledge.support.KnowledgeRowViews;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** {@link KnowledgeEntryReadPort} 的域侧实现：知识条目按 id / 租户 / 分页读。 */
@Component
public class KnowledgeEntryReadAdapter implements KnowledgeEntryReadPort {

    private final DocumentQueryService documentQuery;
    private final KnowledgeTagRepository knowledgeTagRepository;

    public KnowledgeEntryReadAdapter(DocumentQueryService documentQuery,
                                     KnowledgeTagRepository knowledgeTagRepository) {
        this.documentQuery = documentQuery;
        this.knowledgeTagRepository = knowledgeTagRepository;
    }

    @Override
    public KnowledgeRowView getKnowledgeByIdOnly(String id) {
        return KnowledgeRowViews.rowView(documentQuery.getKnowledgeByIdOnly(
                IdCodec.required(id, "knowledge_id")));
    }

    @Override
    public List<KnowledgeRowView> getKnowledgeBatch(long tenantId, List<String> ids) {
        return KnowledgeRowViews.rowViews(documentQuery.getKnowledgeBatch(tenantId, toIds(ids)));
    }

    @Override
    public List<KnowledgeRowView> getKnowledgeBatchWithSharedAccess(long tenantId, List<String> ids) {
        return KnowledgeRowViews.rowViews(documentQuery.getKnowledgeBatchWithSharedAccess(tenantId, toIds(ids)));
    }

    @Override
    public KnowledgeRowView getKnowledgeInTenant(long tenantId, String id) {
        return KnowledgeRowViews.rowView(documentQuery.getKnowledgeInTenant(tenantId,
                IdCodec.required(id, "knowledge_id")));
    }

    @Override
    public List<String> listKnowledgeIdsByTagIds(long tenantId, String kbId, List<String> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return List.of();
        }
        return knowledgeTagRepository.listKnowledgeIdsByTagIds(tenantId,
                        IdCodec.required(kbId, "knowledge_base_id"), toIds(tagIds)).stream()
                .map(IdCodec::format)
                .toList();
    }

    @Override
    public KnowledgePageView listKnowledge(String kbId, long page, long pageSize,
            String keyword, String parseStatus, String fileType,
            String folderPath, boolean folderPresent) {
        return KnowledgeRowViews.pageView(documentQuery.listKnowledge(
                IdCodec.required(kbId, "knowledge_base_id"), page, pageSize, keyword, parseStatus,
                fileType, folderPath, folderPresent));
    }

    private static List<Long> toIds(List<String> ids) {
        return ids == null ? List.of() : ids.stream()
                .map(raw -> IdCodec.optional(raw, "id"))
                .filter(Objects::nonNull)
                .toList();
    }
}
