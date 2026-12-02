package com.ragagent.knowledge.adapter;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseWritePort;
import com.ragagent.knowledge.api.chunk.KnowledgeTagView;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.service.base.KnowledgeBaseCommandService;
import com.ragagent.knowledge.service.base.KnowledgeBaseRowViews;
import com.ragagent.knowledge.service.management.KnowledgeTagService;
import org.springframework.stereotype.Component;

/** {@link KnowledgeBaseWritePort} 的域侧实现：知识库建/删/改与标签建/查。 */
@Component
public class KnowledgeBaseWriteAdapter implements KnowledgeBaseWritePort {

    private final KnowledgeBaseCommandService kbCommandService;
    private final KnowledgeTagService knowledgeTagService;
    private final KnowledgeTagRepository knowledgeTagRepository;

    public KnowledgeBaseWriteAdapter(KnowledgeBaseCommandService kbCommandService,
                                     KnowledgeTagService knowledgeTagService,
                                     KnowledgeTagRepository knowledgeTagRepository) {
        this.kbCommandService = kbCommandService;
        this.knowledgeTagService = knowledgeTagService;
        this.knowledgeTagRepository = knowledgeTagRepository;
    }

    @Override
    public KnowledgeBaseRowView createKnowledgeBase(KnowledgeBaseRowView kb) {
        KnowledgeBase saved = kbCommandService.createKnowledgeBase(KnowledgeBaseRowViews.toEntity(kb));
        KnowledgeBaseRowViews.copyInto(kb, saved);
        return KnowledgeBaseRowViews.rowView(saved);
    }

    @Override
    public void deleteKnowledgeBase(String id) {
        kbCommandService.deleteKnowledgeBase(id);
    }

    @Override
    public void updateKnowledgeBase(KnowledgeBaseRowView kb) {
        kbCommandService.updateKnowledgeBaseEntity(KnowledgeBaseRowViews.toEntity(kb));
    }

    @Override
    public KnowledgeTagView createKnowledgeTag(String kbId, String name, String color, int sortOrder) {
        return tagView(knowledgeTagService.createTag(kbId, name, color, sortOrder));
    }

    @Override
    public KnowledgeTagView findKnowledgeTagByName(long tenantId, String kbId, String name) {
        return tagView(knowledgeTagRepository.getByName(tenantId,
                IdCodec.required(kbId, "knowledge_base_id"), name));
    }

    /** 实体 → L1 视图（域内投影；空透传）。 */
    private static KnowledgeTagView tagView(KnowledgeTag t) {
        if (t == null) {
            return null;
        }
        return new KnowledgeTagView(IdCodec.format(t.getId()),
                IdCodec.format(t.getKnowledgeBaseId()), t.getTenantId(),
                t.getName(), t.getColor(), t.getSortOrder());
    }
}
