package com.ragagent.knowledge.adapter;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.catalog.KnowledgeIngestLookupPort;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.base.KnowledgeBaseQueryService;
import com.ragagent.knowledge.service.base.KnowledgeBaseRowViews;
import com.ragagent.knowledge.support.KnowledgeRowViews;
import java.util.List;
import org.springframework.stereotype.Component;

/** {@link KnowledgeIngestLookupPort} 的域侧实现：摄取查重（外部 id / 元数据前缀 / 哈希 / 库范围）。 */
@Component
public class KnowledgeIngestLookupAdapter implements KnowledgeIngestLookupPort {

    private final KnowledgeBaseQueryService kbQueryService;
    private final KnowledgeRepository knowledgeRepository;

    public KnowledgeIngestLookupAdapter(KnowledgeBaseQueryService kbQueryService,
                                        KnowledgeRepository knowledgeRepository) {
        this.kbQueryService = kbQueryService;
        this.knowledgeRepository = knowledgeRepository;
    }

    @Override
    public KnowledgeBaseRowView findKnowledgeBaseRow(String kbId) {
        return KnowledgeBaseRowViews.rowView(kbQueryService.findByIdOnly(
                IdCodec.required(kbId, "knowledge_base_id")));
    }

    @Override
    public KnowledgeRowView findKnowledgeByExternalId(long tenantId, String kbId, String dataSourceId, String externalId) {
        return KnowledgeRowViews.rowView(
                knowledgeRepository.findByExternalId(tenantId,
                        IdCodec.required(kbId, "knowledge_base_id"), dataSourceId, externalId));
    }

    @Override
    public List<KnowledgeRowView> listKnowledgeByMetadataPrefix(long tenantId, String kbId,
            String metadataKey, String rawPrefix) {
        return KnowledgeRowViews.rowViews(
                knowledgeRepository.listByMetadataPrefix(tenantId,
                        IdCodec.required(kbId, "knowledge_base_id"), metadataKey, rawPrefix));
    }

    @Override
    public List<KnowledgeRowView> listKnowledgeLive(long tenantId, String kbId) {
        return KnowledgeRowViews.rowViews(knowledgeRepository.listLive(tenantId,
                IdCodec.required(kbId, "knowledge_base_id")));
    }

    @Override
    public KnowledgeRowView findKnowledgeByHash(String kbId, String fileHash, String fileType) {
        return KnowledgeRowViews.rowView(knowledgeRepository.findByHash(
                IdCodec.required(kbId, "knowledge_base_id"), fileHash, fileType));
    }
}
