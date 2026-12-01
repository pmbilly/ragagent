package com.ragagent.knowledge.adapter;

import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.service.management.KnowledgeBaseService;
import com.ragagent.knowledge.service.management.KnowledgeService;
import com.ragagent.retrieval.api.ChunkFacts;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.KnowledgeDocumentFacts;
import com.ragagent.retrieval.spi.KnowledgeSearchSource;
import java.util.List;

/** 检索 SPI 的知识来源 adapter：组合 KB 元数据、文档可达性与 chunk 回查三个既有服务。 */
public class KnowledgeSearchSourceAdapter implements KnowledgeSearchSource {

    private final KnowledgeBaseService knowledgeBases;
    private final KnowledgeService documents;
    private final ChunkRepository chunks;

    public KnowledgeSearchSourceAdapter(KnowledgeBaseService knowledgeBases,
                                        KnowledgeService documents, ChunkRepository chunks) {
        this.knowledgeBases = knowledgeBases;
        this.documents = documents;
        this.chunks = chunks;
    }

    @Override
    public KnowledgeBaseSearchFacts findSearchFacts(String knowledgeBaseId) {
        return knowledgeBases.findSearchFacts(knowledgeBaseId);
    }

    @Override
    public List<KnowledgeDocumentFacts> findAccessibleDocuments(long tenantId, List<String> knowledgeIds) {
        return documents.findAccessibleDocuments(tenantId, knowledgeIds);
    }

    @Override
    public List<ChunkFacts> findChunks(long tenantId, List<String> chunkIds) {
        return chunks.findChunks(tenantId, chunkIds);
    }
}
