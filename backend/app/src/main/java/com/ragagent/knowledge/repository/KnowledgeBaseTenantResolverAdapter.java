package com.ragagent.knowledge.repository;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.retrieval.spi.KnowledgeBaseTenantResolver;
import org.springframework.stereotype.Component;

/**
 * {@link KnowledgeBaseTenantResolver} 的 knowledge 实现：读属主表 {@code knowledge_bases}。
 *
 * <p>用 {@code findByIdAny}（不过滤软删，等价旧 engine 的裸 JDBC 查询）：租户范围由
 * TenantLine 注入 + RLS 兜底；系统维护通道走 system scope。KB 不存在 fail-closed。</p>
 */
@Component
public class KnowledgeBaseTenantResolverAdapter implements KnowledgeBaseTenantResolver {

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public KnowledgeBaseTenantResolverAdapter(KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    @Override
    public long tenantOf(String knowledgeBaseId) {
        long id = IdCodec.required(knowledgeBaseId, "knowledge_base_id");
        KnowledgeBase kb = knowledgeBaseRepository.findByIdAny(id);
        if (kb == null || kb.getTenantId() == null) {
            throw new IllegalStateException("知识库不存在，无法确定 embeddings 租户归属: " + knowledgeBaseId);
        }
        return kb.getTenantId();
    }
}
