package com.ragagent.knowledge.adapter;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.KnowledgeView;
import com.ragagent.knowledge.api.kb.KnowledgeBaseLookup;
import com.ragagent.knowledge.api.kb.KnowledgeBaseView;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import org.springframework.stereotype.Component;

/**
 * {@link KnowledgeBaseLookup} 的 knowledge 侧实现。
 *
 * <p>全部行读取经 {@link KnowledgeBaseRepository} / {@link KnowledgeRepository}：
 * 过滤条件与迁移前的 wiki 侧直查逐字一致（软删过滤、{@code LIMIT 1}、解析状态判定）。
 * 装配裁剪下缺 mapper 时上下文会整体启动失败，不再由本类静默降级。</p>
 */
@Component
public class KnowledgeBaseLookupAdapter implements KnowledgeBaseLookup {

    private final KnowledgeBaseRepository kbRepository;
    private final KnowledgeRepository knowledgeRepository;

    public KnowledgeBaseLookupAdapter(KnowledgeBaseRepository kbRepository,
                                      KnowledgeRepository knowledgeRepository) {
        this.kbRepository = kbRepository;
        this.knowledgeRepository = knowledgeRepository;
    }

    @Override
    public KnowledgeBaseView knowledgeBaseById(String kbId) {
        KnowledgeBase kb = kbRepository.findByIdOnly(IdCodec.required(kbId, "knowledge_base_id"));
        return view(kb);
    }

    @Override
    public KnowledgeBaseView knowledgeBaseByIdIncludingDeleted(String kbId) {
        KnowledgeBase kb = kbRepository.findByIdAny(IdCodec.required(kbId, "knowledge_base_id"));
        return view(kb);
    }

    @Override
    public KnowledgeView knowledgeById(String knowledgeId) {
        if (knowledgeId == null || knowledgeId.isEmpty()) {
            return null;
        }
        Knowledge kn = knowledgeRepository.findByIdOnly(
                IdCodec.required(knowledgeId, "knowledge_id"));
        return kn == null ? null : new KnowledgeView(IdCodec.format(kn.getId()), kn.getTitle());
    }

    @Override
    public boolean knowledgeGone(String knowledgeId) {
        Knowledge kn;
        try {
            kn = knowledgeRepository.findByIdOnly(
                    IdCodec.required(knowledgeId, "knowledge_id"));
        } catch (Exception e) {
            return true;
        }
        if (kn == null) {
            return true;
        }
        return Knowledge.PARSE_DELETING.equals(kn.getParseStatus())
                || Knowledge.PARSE_CANCELLED.equals(kn.getParseStatus());
    }

    @Override
    public boolean knowledgeExists(String knowledgeId) {
        Knowledge k = knowledgeRepository.findByIdOnly(
                IdCodec.required(knowledgeId, "knowledge_id"));
        return k != null;
    }

    /**
     * 实体 → L1 视图的**域内公用投影**（开放为 {@code public}：装配层
     * {@code session/service/QaWiring} 需要把 KB 交给 chat 管线，
     * 而实体不许越层 ⇒ 复用同一份投影，避免映射逻辑两处漂移）。
     */
    public static KnowledgeBaseView view(KnowledgeBase kb) {
        if (kb == null) {
            return null;
        }
        KnowledgeBaseView v = new KnowledgeBaseView();
        v.setId(IdCodec.format(kb.getId()));
        v.setTenantId(kb.getTenantId() == null ? 0L : kb.getTenantId());
        v.setName(kb.getName());
        v.setType(kb.getType());
        v.setDescription(kb.getDescription());
        v.setCreatorId(IdCodec.format(kb.getCreatorId()));
        v.setSummaryModelId(IdCodec.format(kb.getSummaryModelId()));
        v.setEmbeddingModelId(IdCodec.format(kb.getEmbeddingModelId()));
        v.setWikiEnabled(kb.getIndexingStrategy() != null && kb.getIndexingStrategy().isWikiEnabled());
        v.setWikiConfig(kb.getWikiConfig());
        v.setVectorEnabled(kb.getIndexingStrategy() != null && kb.getIndexingStrategy().isVectorEnabled());
        v.setKeywordEnabled(kb.getIndexingStrategy() != null && kb.getIndexingStrategy().isKeywordEnabled());
        v.setExtractConfig(kb.getExtractConfig());
        v.setCreatedAt(kb.getCreatedAt());
        v.setUpdatedAt(kb.getUpdatedAt());
        return v;
    }
}
