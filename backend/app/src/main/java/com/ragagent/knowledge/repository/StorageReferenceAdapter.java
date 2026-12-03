package com.ragagent.knowledge.repository;

import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.storage.api.StorageReferenceProvider;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * {@link StorageReferenceProvider} 的 knowledge 实现：读属主表 {@code knowledges} /
 * {@code knowledge_bases}。{@code resource_bindings} 由 storage 先读，本适配器只接收
 * 知识文档 id 并回传存活的 KB 归属。
 */
@Component
public class StorageReferenceAdapter implements StorageReferenceProvider {

    private final KnowledgeRepository knowledgeRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public StorageReferenceAdapter(KnowledgeRepository knowledgeRepository,
            KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeRepository = knowledgeRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    @Override
    public int countBoundKnowledgeBases(long tenantId, long storageBackendId) {
        return Math.toIntExact(
                knowledgeBaseRepository.countByStorageBackendId(tenantId, storageBackendId));
    }

    @Override
    public boolean isReferencedByKnowledgeBase(long tenantId, long kbId, List<Long> knowledgeIds) {
        List<Knowledge> documents = knowledgeRepository.listByIds(tenantId, knowledgeIds);
        boolean inBase = documents.stream()
                .anyMatch(doc -> Objects.equals(doc.getKnowledgeBaseId(), kbId));
        if (!inBase) {
            return false;
        }
        // 旧 SQL 还要求知识库行存活且租户一致；findByIds 已过滤软删，租户在内存比对。
        return knowledgeBaseRepository.findByIds(List.of(kbId)).stream()
                .anyMatch(kb -> Objects.equals(kb.getId(), kbId)
                        && Objects.equals(kb.getTenantId(), tenantId));
    }

    @Override
    public List<Long> knowledgeBaseIdsForBinding(long tenantId, List<Long> knowledgeIds) {
        LinkedHashSet<Long> candidates = new LinkedHashSet<>();
        for (Knowledge doc : knowledgeRepository.listByIds(tenantId, knowledgeIds)) {
            if (doc.getKnowledgeBaseId() != null) {
                candidates.add(doc.getKnowledgeBaseId());
            }
        }
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<Long> alive = new ArrayList<>();
        for (KnowledgeBase kb : knowledgeBaseRepository.findByIds(new ArrayList<>(candidates))) {
            if (Objects.equals(kb.getTenantId(), tenantId)) {
                alive.add(kb.getId());
            }
        }
        return alive;
    }
}
