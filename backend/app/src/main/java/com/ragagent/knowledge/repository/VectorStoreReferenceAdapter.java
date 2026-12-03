package com.ragagent.knowledge.repository;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.vectorstore.api.VectorStoreReferenceProvider;
import org.springframework.stereotype.Component;

/**
 * {@link VectorStoreReferenceProvider} 的 knowledge 实现：读属主表 {@code knowledge_bases}。
 *
 * <p>租户范围由 TenantLine 注入 + RLS 兜底；vectorstore 只拿到计数。</p>
 */
@Component
public class VectorStoreReferenceAdapter implements VectorStoreReferenceProvider {

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public VectorStoreReferenceAdapter(KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    @Override
    public long countBoundKnowledgeBases(String vectorStoreId) {
        return knowledgeBaseRepository.countByVectorStoreId(
                IdCodec.required(vectorStoreId, "vector_store_id"));
    }
}
