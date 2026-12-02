package com.ragagent.knowledge.task.ingest;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.domain.span.SpanRef;
import com.ragagent.knowledge.index.ChunkVectorIndexer;
import com.ragagent.knowledge.index.KnowledgeVectorWrites;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.service.image.ExtractedImageStore;
import com.ragagent.modelruntime.api.Embedder;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.retrieval.api.IndexEngine;
import com.ragagent.retrieval.api.NameSpace;
import com.ragagent.retrieval.api.RetrieveGraphRepository;
import com.ragagent.retrieval.api.VectorIndexStore;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 入库索引阶段：预清理、失败清场、向量化与向量/图谱清理。
 *
 * <p>从 {@link KnowledgeProcessWorker} 抽出；不变式保持：先删旧 chunk（无条件）+
 * 向量（仅启用且模型可用）+ 旧图谱（失败仅告警），失败清理只删本次尝试的 chunk。</p>
 */
public final class KnowledgeIndexStage {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexStage.class);

    private final ChunkRepository chunkRepository;
    private final ExtractedImageStore extractedImageStore;
    private final VectorIndexStore vectorStore;
    private final ModelCatalogReader modelCatalog;
    private final KnowledgeVectorWrites vectorWrites;
    private final ChunkVectorIndexer chunkVectorIndexer;
    private final ModelRuntime modelRuntimeAssembler;
    private final RetrieveGraphRepository graphRepository;
    private final SpanRecorder spanTracker;

    public KnowledgeIndexStage(
            ChunkRepository chunkRepository,
            ExtractedImageStore extractedImageStore,
            VectorIndexStore vectorStore,
            ModelCatalogReader modelCatalog,
            KnowledgeVectorWrites vectorWrites,
            ChunkVectorIndexer chunkVectorIndexer,
            ModelRuntime modelRuntimeAssembler,
            RetrieveGraphRepository graphRepository,
            SpanRecorder spanTracker) {
        this.chunkRepository = chunkRepository;
        this.extractedImageStore = extractedImageStore;
        this.vectorStore = vectorStore;
        this.modelCatalog = modelCatalog;
        this.vectorWrites = vectorWrites;
        this.chunkVectorIndexer = chunkVectorIndexer;
        this.modelRuntimeAssembler = modelRuntimeAssembler;
        this.graphRepository = graphRepository;
        this.spanTracker = spanTracker;
    }

    /**
     * 失败清场：chunks 只删本次产出的清单；知识级向量只在代次未变（仍是本次 attempt）时清，
     * 否则会删掉新 attempt 已生成的向量。
     */
    void cleanupFailedAttempt(String knowledgeId, List<String> attemptChunkIds,
            Knowledge k, KnowledgeBase kb, String embeddingModelId, boolean stillOwner) {
        if (!attemptChunkIds.isEmpty()) {
            chunkRepository.deleteByIds(attemptChunkIds.stream()
                    .map(raw -> IdCodec.required(raw, "chunk_id")).toList());
        } else if (stillOwner) {
            log.warn("[KnowledgeProcess] no enumerable chunks; knowledge-wide cleanup for {}", knowledgeId);
            chunkRepository.deleteByKnowledgeId(IdCodec.required(knowledgeId, "knowledge_id"));
        }
        if (stillOwner) {
            deleteKnowledgeVectors(k, kb, embeddingModelId, knowledgeId);
        }
    }

    /** 预清理：回收旧抽取图片 + 删旧 chunks 行（无条件）+ 向量行（仅启用且模型可用）+ 旧图谱（失败仅告警）。 */
    void preClean(Knowledge k, KnowledgeBase kb,
            String embeddingModelId, String knowledgeId) {
        long knowledgeIdValue = IdCodec.required(knowledgeId, "knowledge_id");
        extractedImageStore.releaseFor(k.getTenantId() == null ? 0L : k.getTenantId(),
                knowledgeIdValue);
        chunkRepository.deleteByKnowledgeId(knowledgeIdValue);
        deleteKnowledgeVectors(k, kb, embeddingModelId, knowledgeId);
        deleteGraphData(IdCodec.format(k.getKnowledgeBaseId()), knowledgeId);
    }

    /**
     * 向量化：绑定外部 store 的 KB 走引擎口（embedding 与分批重试由引擎承担，本地 pg
     * 直连只服务未绑定 KB）；index 内容 = title + chunk 的 embeddingContent；向量化
     * 未启用 → embedding 阶段记 skip。
     */
    void embedChunks(Knowledge k, KnowledgeBase kb, String embeddingModelId,
            List<Chunk> chunks, String knowledgeId, int attempt) throws Exception {
        if (embeddingModelId == null) {
            skipStageSpan(attempt, knowledgeId, KnowledgeProcessingSpan.STAGE_EMBEDDING, "skipped");
            return;
        }
        SpanRef embedSpan = beginStageSpan(attempt, knowledgeId,
                KnowledgeProcessingSpan.STAGE_EMBEDDING,
                Map.of(
                        "chunks_to_embed", chunks.size(),
                        "model_id", IdCodec.format(k.getEmbeddingModelId())));
        try {
            chunkVectorIndexer.indexChunks(kb, chunks);
        } catch (BizException e) {
            throw new IllegalStateException(
                    e.getMessage() == null ? e.toString() : e.getMessage(), e);
        }
        endStageSpan(embedSpan, Map.of(
                "chunks_embedded", chunks.size()));
    }

    /** 清该知识在源 KB 命名空间下的旧图谱（失败仅告警——图里可能本来就没有这条知识）。 */
    private void deleteGraphData(String knowledgeBaseId, String knowledgeId) {
        try {
            graphRepository.delGraph(List.of(new NameSpace(
                    knowledgeBaseId, knowledgeId)));
        } catch (RuntimeException e) {
            log.warn("Failed to delete existing graph data (may not exist)", e);
        }
    }

    /**
     * 知识删除/重处理的向量行清理——写链改道：绑定 store 的 KB 走引擎口
     * （GetEmbeddingModel → DeleteByKnowledgeIDList）；未绑定保持 pg 直连。
     */
    private void deleteKnowledgeVectors(Knowledge k, KnowledgeBase kb,
            String embeddingModelId, String knowledgeId) {
        IndexEngine boundEngine = vectorWrites.boundEngine(kb, k.getTenantId());
        if (boundEngine != null) {
            try {
                Embedder emb = modelRuntimeAssembler.getEmbeddingModel(
                        IdCodec.format(kb.getEmbeddingModelId()));
                boundEngine.deleteByKnowledgeIdList(List.of(knowledgeId),
                        emb.getDimensions(), kb.getType());
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(
                        e.getMessage() == null ? String.valueOf(e) : e.getMessage(), e);
            }
            return;
        }
        if (embeddingModelId != null) {
            vectorStore.deleteByKnowledgeId(List.of(knowledgeId));
        }
    }

    /** 解析本知识使用的 embedding 模型 id；null = 向量/关键词都关（embedding 阶段跳过）。 */
    String resolveEmbeddingModelId(Knowledge k, KnowledgeBase kb) {
        if (!(kb.getIndexingStrategy().isVectorEnabled() || kb.getIndexingStrategy().isKeywordEnabled())) {
            return null;
        }
        Long modelId = k.getEmbeddingModelId() == null
                ? kb.getEmbeddingModelId() : k.getEmbeddingModelId();
        if (modelId == null) {
            throw new IllegalStateException("embedding model is not configured");
        }
        String rawModelId = IdCodec.format(modelId);
        ModelRowView model = modelCatalog.findModelVisible(k.getTenantId(), rawModelId);
        if (model == null) {
            throw new IllegalStateException("embedding model not found: " + rawModelId);
        }
        return rawModelId;
    }

    private SpanRef beginStageSpan(int attempt, String knowledgeId,
            String stage, Map<String, Object> input) {
        if (attempt <= 0) {
            return null;
        }
        return spanTracker.beginStage(IdCodec.required(knowledgeId, "knowledge_id"), attempt, stage, input);
    }

    private void endStageSpan(SpanRef span, Map<String, Object> output) {
        if (span != null) {
            spanTracker.endSpan(span, output);
        }
    }

    /** 无 begin 记录时先合成一行再 skip（保 schema 不变量）。 */
    private void skipStageSpan(int attempt, String knowledgeId, String stage, String reason) {
        if (attempt <= 0) {
            return;
        }
        SpanRef span = spanTracker.lookupStage(IdCodec.required(knowledgeId, "knowledge_id"), attempt, stage);
        if (span == null) {
            span = spanTracker.beginStage(IdCodec.required(knowledgeId, "knowledge_id"), attempt, stage, null);
        }
        if (span != null) {
            spanTracker.skipSpan(span, reason);
        }
    }
}
