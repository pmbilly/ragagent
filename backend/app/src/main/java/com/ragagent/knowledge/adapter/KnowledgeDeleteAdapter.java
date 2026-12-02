package com.ragagent.knowledge.adapter;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.catalog.KnowledgeDeletePort;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.document.KnowledgeRecycleService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Component;

/** {@link KnowledgeDeletePort} 的域侧实现：软删/硬删与批量硬删。 */
@Component
public class KnowledgeDeleteAdapter implements KnowledgeDeletePort {

    private final KnowledgeRecycleService recycleService;
    private final KnowledgeRepository knowledgeRepository;

    public KnowledgeDeleteAdapter(KnowledgeRecycleService recycleService,
                                  KnowledgeRepository knowledgeRepository) {
        this.recycleService = recycleService;
        this.knowledgeRepository = knowledgeRepository;
    }

    @Override
    public String deleteKnowledge(String id) {
        return recycleService.recycleOne(id);
    }

    @Override
    public void softDeleteKnowledgeFull(String knowledgeId, long tenantId, OffsetDateTime now) {
        // 同步 worker 没有租户上下文，走显式租户的回收用例（软删 + 文件/图片/索引清理）。
        recycleService.recycleForTenant(tenantId, knowledgeId, now);
    }

    @Override
    public void hardDeleteKnowledge(String knowledgeId, long tenantId) {
        recycleService.recycleForTenant(tenantId, knowledgeId, OffsetDateTime.now(ZoneOffset.UTC));
        knowledgeRepository.hardDelete(IdCodec.required(knowledgeId, "knowledge_id"), tenantId);
    }

    @Override
    public void hardDeleteKnowledgeBatch(long tenantId, List<String> knowledgeIds) {
        if (knowledgeIds != null) {
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            for (String id : knowledgeIds) {
                recycleService.recycleForTenant(tenantId, id, now);
            }
        }
        knowledgeRepository.hardDeleteBatch(tenantId, knowledgeIds.stream()
                .map(id -> IdCodec.required(id, "knowledge_id")).toList());
    }
}
