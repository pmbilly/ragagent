package com.ragagent.knowledge.adapter;

import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.api.kb.KnowledgePageView;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.service.document.DocumentQueryService;
import com.ragagent.knowledge.support.KnowledgeRowViews;
import java.util.List;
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
        return KnowledgeRowViews.rowView(documentQuery.getKnowledgeByIdOnly(id));
    }

    @Override
    public List<KnowledgeRowView> getKnowledgeBatch(long tenantId, List<String> ids) {
        return KnowledgeRowViews.rowViews(documentQuery.getKnowledgeBatch(tenantId, ids));
    }

    @Override
    public List<KnowledgeRowView> getKnowledgeBatchWithSharedAccess(long tenantId, List<String> ids) {
        return KnowledgeRowViews.rowViews(documentQuery.getKnowledgeBatchWithSharedAccess(tenantId, ids));
    }

    @Override
    public KnowledgeRowView getKnowledgeInTenant(long tenantId, String id) {
        return KnowledgeRowViews.rowView(documentQuery.getKnowledgeInTenant(tenantId, id));
    }

    @Override
    public List<String> listKnowledgeIdsByTagIds(long tenantId, String kbId, List<String> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return List.of();
        }
        return knowledgeTagRepository.listKnowledgeIdsByTagIds(tenantId, kbId, tagIds);
    }

    @Override
    public KnowledgePageView listKnowledge(String kbId, long page, long pageSize,
            String keyword, String parseStatus, String fileType,
            String folderPath, boolean folderPresent) {
        return KnowledgeRowViews.pageView(documentQuery.listKnowledge(kbId, page, pageSize, keyword, parseStatus,
                fileType, folderPath, folderPresent));
    }
}
