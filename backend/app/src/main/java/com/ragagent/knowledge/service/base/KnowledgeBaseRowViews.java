package com.ragagent.knowledge.service.base;

import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.knowledge.domain.KnowledgeBase;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识库实体 → 行视图的**域内单一映射**（供端口适配器、KB 控制器与 L1 dto 调用点共用）。
 *
 * <p>实体在 `knowledge/domain`；L1 的 {@code KnowledgeBaseReadPort} 知识库面、
 * {@code KnowledgeBaseResponse} 线格式与 {@code KnowledgeBaseViews} 投影都改吃视图 ⇒
 * 域内所有"喂实体"的点统一经本类（避免映射逻辑多处漂移，同 {@code ChunkRowViews}/{@code TagViews} 先例）。</p>
 */
public final class KnowledgeBaseRowViews {

    private KnowledgeBaseRowViews() {
    }

    /** 实体 → 行视图（逐字段搬运；null 透传）。 */
    public static KnowledgeBaseRowView rowView(KnowledgeBase e) {
        if (e == null) {
            return null;
        }
        KnowledgeBaseRowView v = new KnowledgeBaseRowView();
        v.setId(IdCodec.format(e.getId()));
        v.setName(e.getName());
        v.setType(e.getType());
        v.setIsTemporary(e.isIsTemporary());
        v.setDescription(e.getDescription());
        v.setTenantId(e.getTenantId());
        v.setCreatorId(IdCodec.format(e.getCreatorId()));
        v.setChunkingConfig(KnowledgeBaseConfigMaps.toView(e.getChunkingConfig()));
        v.setImageProcessingConfig(KnowledgeBaseConfigMaps.toView(e.getImageProcessingConfig()));
        v.setEmbeddingModelId(IdCodec.format(e.getEmbeddingModelId()));
        v.setSummaryModelId(IdCodec.format(e.getSummaryModelId()));
        v.setVlmConfig(KnowledgeBaseConfigMaps.toView(e.getVlmConfig()));
        v.setAsrConfig(KnowledgeBaseConfigMaps.toView(e.getAsrConfig()));
        v.setStorageProviderConfig(KnowledgeBaseConfigMaps.toView(e.getStorageProviderConfig()));
        v.setStorageBackendId(IdCodec.format(e.getStorageBackendId()));
        v.setStorageConfig(KnowledgeBaseConfigMaps.toView(e.getStorageConfig()));
        v.setVectorStoreId(IdCodec.format(e.getVectorStoreId()));
        v.setExtractConfig(e.getExtractConfig());
        v.setFaqConfig(e.getFaqConfig());
        v.setQuestionGenerationConfig(e.getQuestionGenerationConfig());
        v.setAutoTagConfig(e.getAutoTagConfig());
        v.setWikiConfig(e.getWikiConfig());
        v.setIndexingStrategy(KnowledgeBaseConfigMaps.toView(e.getIndexingStrategy()));
        v.setCreatedAt(e.getCreatedAt());
        v.setUpdatedAt(e.getUpdatedAt());
        v.setDeletedAt(e.getDeletedAt());
        v.setIsPinned(e.isIsPinned());
        v.setPinnedAt(e.getPinnedAt());
        v.setKnowledgeCount(e.getKnowledgeCount());
        v.setChunkCount(e.getChunkCount());
        v.setIsProcessing(e.isIsProcessing());
        v.setProcessingCount(e.getProcessingCount());
        v.setShareCount(e.getShareCount());
        v.setCreatorName(e.getCreatorName());
        return v;
    }

    /** 批量（null 安全）。 */
    public static List<KnowledgeBaseRowView> rowViews(List<KnowledgeBase> rows) {
        if (rows == null) {
            return List.of();
        }
        List<KnowledgeBaseRowView> out = new ArrayList<>(rows.size());
        for (KnowledgeBase e : rows) {
            out.add(rowView(e));
        }
        return out;
    }

    /** 行视图 → 实体（写面用；经实体 setter ⇒ 保留归一语义；null 透传）。 */
    public static KnowledgeBase toEntity(KnowledgeBaseRowView v) {
        if (v == null) {
            return null;
        }
        KnowledgeBase e = new KnowledgeBase();
        e.setId(IdCodec.optional(v.getId(), "id"));
        e.setName(v.getName());
        e.setType(v.getType());
        e.setIsTemporary(v.isIsTemporary());
        e.setDescription(v.getDescription());
        e.setTenantId(v.getTenantId());
        e.setCreatorId(IdCodec.optional(v.getCreatorId(), "creator_id"));
        e.setChunkingConfig(KnowledgeBaseConfigMaps.toDomain(v.getChunkingConfig()));
        e.setImageProcessingConfig(KnowledgeBaseConfigMaps.toDomain(v.getImageProcessingConfig()));
        e.setEmbeddingModelId(IdCodec.optional(v.getEmbeddingModelId(), "embedding_model_id"));
        e.setSummaryModelId(IdCodec.optional(v.getSummaryModelId(), "summary_model_id"));
        e.setVlmConfig(KnowledgeBaseConfigMaps.toDomain(v.getVlmConfig()));
        e.setAsrConfig(KnowledgeBaseConfigMaps.toDomain(v.getAsrConfig()));
        e.setStorageProviderConfig(KnowledgeBaseConfigMaps.toDomain(v.getStorageProviderConfig()));
        e.setStorageBackendId(IdCodec.optional(v.getStorageBackendId(), "storage_backend_id"));
        e.setStorageConfig(KnowledgeBaseConfigMaps.toDomain(v.getStorageConfig()));
        e.setVectorStoreId(IdCodec.optional(v.getVectorStoreId(), "vector_store_id"));
        e.setExtractConfig(JsonMappers.toJsonNode(v.getExtractConfig()));
        e.setFaqConfig(JsonMappers.toJsonNode(v.getFaqConfig()));
        e.setQuestionGenerationConfig(JsonMappers.toJsonNode(v.getQuestionGenerationConfig()));
        e.setAutoTagConfig(JsonMappers.toJsonNode(v.getAutoTagConfig()));
        e.setWikiConfig(JsonMappers.toJsonNode(v.getWikiConfig()));
        e.setIndexingStrategy(KnowledgeBaseConfigMaps.toDomain(v.getIndexingStrategy()));
        e.setCreatedAt(v.getCreatedAt());
        e.setUpdatedAt(v.getUpdatedAt());
        e.setDeletedAt(v.getDeletedAt());
        e.setIsPinned(v.isIsPinned());
        e.setPinnedAt(v.getPinnedAt());
        e.setKnowledgeCount(v.getKnowledgeCount());
        e.setChunkCount(v.getChunkCount());
        e.setIsProcessing(v.isIsProcessing());
        e.setProcessingCount(v.getProcessingCount());
        e.setShareCount(v.getShareCount());
        e.setCreatorName(v.getCreatorName());
        return e;
    }

    /** 把落库后的实体字段回填到传入视图（保持"同对象被填充"的旧语义；null 安全）。 */
    public static void copyInto(KnowledgeBaseRowView v, KnowledgeBase e) {
        if (v == null || e == null) {
            return;
        }
        KnowledgeBaseRowView fresh = rowView(e);
        v.setId(fresh.getId());
        v.setName(fresh.getName());
        v.setType(fresh.getType());
        v.setIsTemporary(fresh.isIsTemporary());
        v.setDescription(fresh.getDescription());
        v.setTenantId(fresh.getTenantId());
        v.setCreatorId(fresh.getCreatorId());
        v.setChunkingConfig(fresh.getChunkingConfig());
        v.setImageProcessingConfig(fresh.getImageProcessingConfig());
        v.setEmbeddingModelId(fresh.getEmbeddingModelId());
        v.setSummaryModelId(fresh.getSummaryModelId());
        v.setVlmConfig(fresh.getVlmConfig());
        v.setAsrConfig(fresh.getAsrConfig());
        v.setStorageProviderConfig(fresh.getStorageProviderConfig());
        v.setStorageBackendId(fresh.getStorageBackendId());
        v.setStorageConfig(fresh.getStorageConfig());
        v.setVectorStoreId(fresh.getVectorStoreId());
        v.setExtractConfig(fresh.getExtractConfig());
        v.setFaqConfig(fresh.getFaqConfig());
        v.setQuestionGenerationConfig(fresh.getQuestionGenerationConfig());
        v.setAutoTagConfig(fresh.getAutoTagConfig());
        v.setWikiConfig(fresh.getWikiConfig());
        v.setIndexingStrategy(fresh.getIndexingStrategy());
        v.setCreatedAt(fresh.getCreatedAt());
        v.setUpdatedAt(fresh.getUpdatedAt());
        v.setDeletedAt(fresh.getDeletedAt());
        v.setIsPinned(fresh.isIsPinned());
        v.setPinnedAt(fresh.getPinnedAt());
        v.setKnowledgeCount(fresh.getKnowledgeCount());
        v.setChunkCount(fresh.getChunkCount());
        v.setIsProcessing(fresh.isIsProcessing());
        v.setProcessingCount(fresh.getProcessingCount());
        v.setShareCount(fresh.getShareCount());
        v.setCreatorName(fresh.getCreatorName());
    }
}
