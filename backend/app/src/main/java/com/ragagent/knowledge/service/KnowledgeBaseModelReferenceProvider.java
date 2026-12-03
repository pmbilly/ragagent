package com.ragagent.knowledge.service;

import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.model.api.ModelReferenceProvider;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * {@link ModelReferenceProvider} 的 knowledge 实现：知识库的模型绑定。
 *
 * <p>读取属主域自己的 {@code knowledge_bases}；租户范围优先由 TenantLine 注入（生产），
 * H2/测试（tenant-line=off）再由本类按 {@code tenantId} 过滤兜底。排序与旧 SQL
 * {@code ORDER BY name ASC, id ASC} 一致。</p>
 */
@Component
public class KnowledgeBaseModelReferenceProvider implements ModelReferenceProvider {

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public KnowledgeBaseModelReferenceProvider(KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    @Override
    public Kind kind() {
        return Kind.KNOWLEDGE_BASE;
    }

    @Override
    public List<Reference> references(long tenantId, String modelId) {
        List<KnowledgeBase> candidates = new ArrayList<>();
        for (KnowledgeBase kb : knowledgeBaseRepository.listAll()) {
            if (Objects.equals(kb.getTenantId(), tenantId)) {
                candidates.add(kb);
            }
        }
        candidates.sort(Comparator
                .comparing(KnowledgeBase::getName, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(KnowledgeBase::getId, Comparator.nullsLast(Comparator.naturalOrder())));

        List<Reference> out = new ArrayList<>();
        for (KnowledgeBase kb : candidates) {
            List<String> bindings = bindings(kb, modelId);
            if (!bindings.isEmpty()) {
                out.add(new Reference(String.valueOf(kb.getId()), kb.getName(), bindings));
            }
        }
        return out;
    }

    /** 绑定标签与顺序沿用旧 ModelService.kbBindings。 */
    private static List<String> bindings(KnowledgeBase kb, String modelId) {
        List<String> bindings = new ArrayList<>();
        if (modelId.equals(stringOrNull(kb.getEmbeddingModelId()))) {
            bindings.add("embedding_model");
        }
        if (modelId.equals(stringOrNull(kb.getSummaryModelId()))) {
            bindings.add("summary_model");
        }
        if (kb.getImageProcessingConfig() != null
                && modelId.equals(kb.getImageProcessingConfig().getModelId())) {
            bindings.add("image_processing_model");
        }
        if (kb.getVlmConfig() != null && modelId.equals(kb.getVlmConfig().getModelId())) {
            bindings.add("vlm_model");
        }
        if (kb.getAsrConfig() != null && modelId.equals(kb.getAsrConfig().getModelId())) {
            bindings.add("asr_model");
        }
        if (kb.getWikiConfig() != null
                && modelId.equals(kb.getWikiConfig().path("synthesisModelId").asText(null))) {
            bindings.add("wiki_synthesis_model");
        }
        return bindings;
    }

    private static String stringOrNull(Long value) {
        return value == null ? null : String.valueOf(value);
    }
}
