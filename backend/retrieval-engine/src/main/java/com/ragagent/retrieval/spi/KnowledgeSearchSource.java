package com.ragagent.retrieval.spi;

import com.ragagent.retrieval.api.ChunkFacts;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.KnowledgeDocumentFacts;
import java.util.List;

/**
 * 检索域的知识来源端口（由 app 组合知识库/文档/块三个仓储实现）。
 *
 * <p>查询异常照抛；查不到返回 null/空列表，语义与合并前的三个 Gateway 一致。</p>
 */
public interface KnowledgeSearchSource {

    KnowledgeBaseSearchFacts findSearchFacts(String knowledgeBaseId);

    List<KnowledgeDocumentFacts> findAccessibleDocuments(long tenantId, List<String> knowledgeIds);

    List<ChunkFacts> findChunks(long tenantId, List<String> chunkIds);
}
