package com.ragagent.knowledge.wiki.service.ingest;

import com.ragagent.knowledge.api.KnowledgeView;
import com.ragagent.knowledge.api.chunk.ChunkPort;
import com.ragagent.knowledge.api.chunk.KnowledgeSpanPort;
import com.ragagent.knowledge.api.kb.KnowledgeBaseLookup;
import com.ragagent.knowledge.api.kb.KnowledgeBaseView;
import com.ragagent.knowledge.wiki.service.page.WikiPageService;
import com.ragagent.modelruntime.api.ChunkView;
import java.util.List;

/**
 * 摄取各阶段共享的依赖上下文（map/reduce/finalize/run 共用）。
 *
 * <p>只放依赖与薄查询；带状态的批次上下文构造在 {@link WikiIngestRunContext}。</p>
 */
final class WikiIngestStageContext {

    final WikiIngestService ingestService;
    final WikiPageService wikiService;
    final WikiIngestCitePipeline citePipeline;
    final WikiIngestDedupService dedupService;

    /** wiki 批次 span 门面（knowledge 侧适配真实上报，追踪器缺席时 no-op）。 */
    final KnowledgeSpanPort spans;

    private final ChunkPort chunkPort;
    private final KnowledgeBaseLookup kbLookup;

    WikiIngestStageContext(WikiIngestService ingestService,
                           WikiPageService wikiService,
                           WikiIngestCitePipeline citePipeline,
                           WikiIngestDedupService dedupService,
                           KnowledgeSpanPort spans,
                           ChunkPort chunkPort,
                           KnowledgeBaseLookup kbLookup) {
        this.ingestService = ingestService;
        this.wikiService = wikiService;
        this.citePipeline = citePipeline;
        this.dedupService = dedupService;
        this.spans = spans;
        this.chunkPort = chunkPort;
        this.kbLookup = kbLookup;
    }

    /** 按知识文档读取文本 chunk（薄委托，原在 handler）。 */
    List<ChunkView> listTextChunksByKnowledgeId(long tenantId, String knowledgeId) {
        return chunkPort.textChunks(tenantId, knowledgeId);
    }

    /** 按 id 取知识视图（薄委托，原在 handler）。 */
    KnowledgeView getKnowledgeByIdOnly(String knowledgeId) {
        if (knowledgeId == null || knowledgeId.isEmpty()) {
            return null;
        }
        return kbLookup.knowledgeById(knowledgeId);
    }

    /** 按 id 取知识库视图（薄委托，原在 handler）。 */
    KnowledgeBaseView getKnowledgeBaseByIdOnly(String kbId) {
        if (kbId == null || kbId.isEmpty()) {
            return null;
        }
        return kbLookup.knowledgeBaseById(kbId);
    }
}
