package com.ragagent.knowledge.dto.kb;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.config.AsrConfigView;
import com.ragagent.knowledge.api.config.ChunkingConfigView;
import com.ragagent.knowledge.api.config.ImageProcessingConfigView;
import com.ragagent.knowledge.api.config.IndexingStrategyView;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeBaseVlmConfig;
import com.ragagent.knowledge.service.base.KnowledgeBaseConfigMaps;

public record CreateKnowledgeBaseRequest(
        String name,
        String description,
        String type,
        String embeddingModelId,
        String summaryModelId,
        ChunkingConfigView chunkingConfig,
        ImageProcessingConfigView imageProcessingConfig,
        VlmConfigRequest vlmConfig,
        AsrConfigView asrConfig,
        IndexingStrategyView indexingStrategy,
        JsonNode extractConfig,
        JsonNode faqConfig,
        JsonNode questionGenerationConfig,
        JsonNode autoTagConfig,
        JsonNode wikiConfig,
        String storageBackendId,
        String storageProvider,
        String vectorStoreId) {

    /** 空请求体（全默认创建）。 */
    public static CreateKnowledgeBaseRequest empty() {
        return new CreateKnowledgeBaseRequest(null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null);
    }

    /** VLM 配置的请求形态：比响应视图多 {@code apiKey}（凭据只进不出）。 */
    public record VlmConfigRequest(
            Boolean enabled,
            String modelId,
            String descriptionLanguage,
            String customInstructions,
            String modelName,
            String baseUrl,
            String apiKey,
            String interfaceType) {

        public KnowledgeBaseVlmConfig toDomain() {
            KnowledgeBaseVlmConfig c = new KnowledgeBaseVlmConfig();
            c.setEnabled(Boolean.TRUE.equals(enabled));
            if (modelId != null) c.setModelId(modelId);
            c.setDescriptionLanguage(descriptionLanguage);
            c.setCustomInstructions(customInstructions);
            if (modelName != null) c.setModelName(modelName);
            if (baseUrl != null) c.setBaseUrl(baseUrl);
            if (apiKey != null) c.setApiKey(apiKey);
            if (interfaceType != null) c.setInterfaceType(interfaceType);
            return c;
        }
    }

    /** 组装待落库实体（未指定字段保持缺省，由服务层默认值链补齐）。 */
    public KnowledgeBase toEntity() {
        KnowledgeBase kb = new KnowledgeBase();
        if (name != null) kb.setName(name);
        kb.setDescription(description);
        if (type != null) kb.setType(type);
        kb.setEmbeddingModelId(IdCodec.optional(embeddingModelId, "embedding_model_id"));
        kb.setSummaryModelId(IdCodec.optional(summaryModelId, "summary_model_id"));
        if (chunkingConfig != null) kb.setChunkingConfig(KnowledgeBaseConfigMaps.toDomain(chunkingConfig));
        if (imageProcessingConfig != null) kb.setImageProcessingConfig(KnowledgeBaseConfigMaps.toDomain(imageProcessingConfig));
        if (vlmConfig != null) kb.setVlmConfig(vlmConfig.toDomain());
        if (asrConfig != null) kb.setAsrConfig(KnowledgeBaseConfigMaps.toDomain(asrConfig));
        if (indexingStrategy != null) kb.setIndexingStrategy(KnowledgeBaseConfigMaps.toDomain(indexingStrategy));
        kb.setExtractConfig(extractConfig);
        kb.setFaqConfig(faqConfig);
        kb.setQuestionGenerationConfig(questionGenerationConfig);
        kb.setAutoTagConfig(autoTagConfig);
        kb.setWikiConfig(wikiConfig);
        kb.setStorageBackendId(IdCodec.optional(storageBackendId, "storage_backend_id"));
        if (storageProvider != null) kb.setStorageProvider(storageProvider);
        kb.setVectorStoreId(IdCodec.optional(vectorStoreId, "vector_store_id"));
        return kb;
    }
}
