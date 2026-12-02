package com.ragagent.knowledge.adapter;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.base.KnowledgeBaseQueryService;
import com.ragagent.knowledge.service.base.KnowledgeBaseRowViews;
import java.util.List;
import org.springframework.stereotype.Component;

/** {@link KnowledgeBaseReadPort} 的域侧实现：知识库读与访问闸门。 */
@Component
public class KnowledgeBaseReadAdapter implements KnowledgeBaseReadPort {

    private final KnowledgeBaseQueryService kbQueryService;
    private final KnowledgeRepository knowledgeRepository;

    public KnowledgeBaseReadAdapter(KnowledgeBaseQueryService kbQueryService,
                                    KnowledgeRepository knowledgeRepository) {
        this.kbQueryService = kbQueryService;
        this.knowledgeRepository = knowledgeRepository;
    }

    @Override
    public KnowledgeBaseRowView getKnowledgeBase(String id) {
        return KnowledgeBaseRowViews.rowView(kbQueryService.getKnowledgeBase(IdCodec.required(id, "knowledge_base_id")));
    }

    @Override
    public List<KnowledgeBaseRowView> listKnowledgeBases(String creator) {
        return KnowledgeBaseRowViews.rowViews(kbQueryService.listKnowledgeBases(creator));
    }

    @Override
    public KnowledgeBaseRowView getAllTenantById(String id) {
        return KnowledgeBaseRowViews.rowView(kbQueryService.getAllTenantById(IdCodec.required(id, "knowledge_base_id")));
    }

    @Override
    public KnowledgeBaseRowView requireKbAccess(String kbId) {
        return KnowledgeBaseRowViews.rowView(kbQueryService.requireKbAccess(kbId));
    }

    @Override
    public String retrieveDriver() {
        return kbQueryService.retrieveDriver();
    }

    @Override
    public boolean hasFiles(String kbId) {
        return knowledgeRepository.hasActiveByKnowledgeBaseId(
                IdCodec.required(kbId, "knowledge_base_id"), TenantContext.currentTenantId());
    }
}
