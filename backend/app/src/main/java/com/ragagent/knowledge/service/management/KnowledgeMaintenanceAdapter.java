package com.ragagent.knowledge.service.management;

import com.ragagent.knowledge.service.base.KnowledgeBaseCommandService;
import com.ragagent.knowledge.service.document.KnowledgeRecycleService;
import com.ragagent.websearch.api.KnowledgeMaintenancePort;
import org.springframework.stereotype.Component;

/**
 * {@link KnowledgeMaintenancePort} 的 knowledge 侧实现：把"删知识条目 / 删知识库"
 * 两个动作转发给域内服务，删除语义（软删、索引清理）留在域内。
 */
@Component
public class KnowledgeMaintenanceAdapter implements KnowledgeMaintenancePort {

    private final KnowledgeRecycleService recycleService;
    private final KnowledgeBaseCommandService kbCommandService;

    public KnowledgeMaintenanceAdapter(KnowledgeRecycleService recycleService,
                                       KnowledgeBaseCommandService kbCommandService) {
        this.recycleService = recycleService;
        this.kbCommandService = kbCommandService;
    }

    @Override
    public void deleteKnowledge(String knowledgeId) {
        recycleService.recycleOne(knowledgeId);
    }

    @Override
    public void deleteKnowledgeBase(String knowledgeBaseId) {
        kbCommandService.deleteKnowledgeBase(knowledgeBaseId);
    }
}
