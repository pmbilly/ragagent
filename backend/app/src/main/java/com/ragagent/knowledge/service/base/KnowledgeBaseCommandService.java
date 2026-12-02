package com.ragagent.knowledge.service.base;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.auth.api.KnowledgeBaseProvisioner;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.api.config.AsrConfigView;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeBaseIndexingStrategy;
import com.ragagent.knowledge.domain.KnowledgeTenants;
import com.ragagent.knowledge.domain.UserKbPin;
import com.ragagent.knowledge.dto.kb.CreateKnowledgeBaseRequest;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.repository.UserKbPinRepository;
import com.ragagent.knowledge.service.document.KnowledgeRecycleService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * KB 命令面：创建、更新、删除、置顶与聊天历史库 provision。
 *
 * <p>校验、异常顺序、隐藏库/计数语义与创建时的绑定默认值链保持不变；
 * 绑定细节委任 {@link KnowledgeBaseBindingService}。</p>
 */
@Service
public class KnowledgeBaseCommandService implements KnowledgeBaseProvisioner {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseCommandService.class);

    private final KnowledgeBaseRepository kbRepository;
    private final KnowledgeRepository knowledgeRepository;
    private final ChunkRepository chunkRepository;
    private final UserKbPinRepository pinRepository;
    private final KnowledgeRecycleService recycleService;
    private final KnowledgeBaseBindingService bindingService;
    private final KnowledgeBaseQueryService queryService;

    public KnowledgeBaseCommandService(KnowledgeBaseRepository kbRepository,
                                       KnowledgeRepository knowledgeRepository,
                                       ChunkRepository chunkRepository,
                                       UserKbPinRepository pinRepository,
                                       KnowledgeRecycleService recycleService,
                                       KnowledgeBaseBindingService bindingService,
                                       KnowledgeBaseQueryService queryService) {
        this.kbRepository = kbRepository;
        this.knowledgeRepository = knowledgeRepository;
        this.chunkRepository = chunkRepository;
        this.pinRepository = pinRepository;
        this.recycleService = recycleService;
        this.bindingService = bindingService;
        this.queryService = queryService;
    }

    // ── 创建 ─────────────────────────────────────────────────────────────
    public KnowledgeBase createKnowledgeBase(KnowledgeBase kb) {

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        kb.setCreatedAt(now);
        kb.setUpdatedAt(now);
        kb.setTenantId(KnowledgeTenants.tenantId());
        String uid = TenantContext.currentUserId();
        // 合成用户（API key）不记录创建者，KB 归租户所有
        if (uid != null && !uid.startsWith("system-")) {
            kb.setCreatorId(parseUserId(uid));
        }
        bindingService.prepareForCreate(kb);
        kbRepository.insert(kb);
        log.info("Knowledge base created successfully, ID: {}, name: {}", kb.getId(), kb.getName());
        return kb;
    }

    /**
     * 跨域命令端口的实现（{@link KnowledgeBaseProvisioner}）：建聊天历史隐藏 KB。
     *
     * <p>归属调整：实体构造原先发生在聊天历史配置端点（auth），现收回本域；
     * 字段与描述逐字保持原样。</p>
     */
    @Override
    public String provisionChatHistoryKnowledgeBase(String embeddingModelId) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setName("__chat_history__");
        kb.setType("document");
        kb.setIsTemporary(true);
        kb.setDescription("Auto-managed knowledge base for chat history message indexing");
        kb.setEmbeddingModelId(IdCodec.required(embeddingModelId, "embedding_model_id"));
        return IdCodec.format(createKnowledgeBase(kb).getId());
    }

    // ── 更新 / 删除 / 置顶 ────────────────────────────────────────────────

    public KnowledgeBase updateKnowledgeBase(KnowledgeBase existing,
                                             String name, String description,
                                             JsonNode config) {
        if (name != null && !name.isEmpty()) {
            existing.setName(name);
        }
        if (description != null) {
            existing.setDescription(description);
        }
        if (config != null) {
            applyUpdateConfig(existing, config);
        }
        existing.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        kbRepository.updateById(existing);
        queryService.fillCounts(existing);
        queryService.fillPin(existing, TenantContext.currentUserId());
        return existing;
    }

    /**
     * 整行更新（跨域视图写回）：VLM 凭据只进不出——视图不含 apiKey，写回前与库中现值合并，
     * 避免覆盖清空。
     */
    public void updateKnowledgeBaseEntity(KnowledgeBase entity) {
        KnowledgeBase current = kbRepository.findByIdAny(entity.getId());
        if (current != null && entity.getVlmConfig() != null && current.getVlmConfig() != null) {
            entity.getVlmConfig().setApiKey(current.getVlmConfig().getApiKey());
        }
        kbRepository.updateById(entity);
    }

    /**
     * 更新请求的 {@code config} 内层 dispatch 键＝Java 字段名（camelCase），与创建请求的
     * {@code CreateKnowledgeBaseRequest} 同名同形；落库面的值类型也按 Java 字段名读写。
     */
    private static void applyUpdateConfig(KnowledgeBase kb, JsonNode config) {
        if (config.hasNonNull("chunkingConfig")) {
            kb.setChunkingConfig(KnowledgeBaseConfigCodec.chunkingFrom(config.get("chunkingConfig")));
        }
        if (config.hasNonNull("imageProcessingConfig")) {
            kb.setImageProcessingConfig(
                    KnowledgeBaseConfigCodec.imageProcessingFrom(config.get("imageProcessingConfig")));
        }
        if (config.hasNonNull("faqConfig")) {
            kb.setFaqConfig(config.get("faqConfig"));
        }
        if (config.hasNonNull("wikiConfig")) {
            kb.setWikiConfig(config.get("wikiConfig"));
        }
        if (config.hasNonNull("autoTagConfig")) {
            kb.setAutoTagConfig(config.get("autoTagConfig"));
        }
        // 音视频转写依赖 KB 的 ASR 配置（编辑器里的「音频处理」）：漏掉这里，
        // 表单能改但保存后仍是空配置，解析时只能退回租户默认模型。
        if (config.hasNonNull("asrConfig")) {
            AsrConfigView asr = JsonMappers.lenient()
                    .convertValue(config.get("asrConfig"), AsrConfigView.class);
            kb.setAsrConfig(KnowledgeBaseConfigMaps.toDomain(asr));
        }
        // indexingStrategy：引用语义 null=不变；hasAnyIndexing 为 false → 400
        // 模型/存储五键：与创建请求同名同形（config 内层 dispatch 键＝Java 字段名，
        // 与 CreateKnowledgeBaseRequest 同名同形）。
        // 注：已有文档时改 embedding 由前端锁定（KBModelConfig 在 ragEnabled && hasFiles
        // 时禁用选择器）；服务端硬门需独立错误码与七语种文案，登记为后续批。
        if (config.hasNonNull("embeddingModelId")) {
            kb.setEmbeddingModelId(IdCodec.optional(
                    config.get("embeddingModelId").asText(""), "embedding_model_id"));
        }
        if (config.hasNonNull("summaryModelId")) {
            kb.setSummaryModelId(IdCodec.optional(
                    config.get("summaryModelId").asText(""), "summary_model_id"));
        }
        if (config.hasNonNull("vlmConfig")) {
            CreateKnowledgeBaseRequest.VlmConfigRequest vlm = JsonMappers.lenient()
                    .convertValue(config.get("vlmConfig"), CreateKnowledgeBaseRequest.VlmConfigRequest.class);
            if (vlm != null && vlm.apiKey() == null && kb.getVlmConfig() != null
                    && kb.getVlmConfig().getApiKey() != null) {
                // 凭据只进不出：请求未带 apiKey 时沿用库中现值
                vlm = new CreateKnowledgeBaseRequest.VlmConfigRequest(vlm.enabled(), vlm.modelId(),
                        vlm.descriptionLanguage(), vlm.customInstructions(), vlm.modelName(),
                        vlm.baseUrl(), kb.getVlmConfig().getApiKey(), vlm.interfaceType());
            }
            if (vlm != null) {
                kb.setVlmConfig(vlm.toDomain());
            }
        }
        if (config.hasNonNull("storageBackendId")) {
            kb.setStorageBackendId(IdCodec.optional(
                    config.get("storageBackendId").asText(""), "storage_backend_id"));
        }
        if (config.hasNonNull("storageProvider")) {
            kb.setStorageProvider(config.get("storageProvider").asText(""));
        }
        if (config.has("indexingStrategy") && config.get("indexingStrategy") != null
                && config.get("indexingStrategy").isObject()) {
            KnowledgeBaseIndexingStrategy strategy = KnowledgeBaseConfigCodec.indexingStrategyFrom(config.get("indexingStrategy"));
            if (!strategy.hasAnyIndexing()) {
                throw BizException.of(KnowledgeCode.INDEXING_STRATEGY_REQUIRED, 400);
            }
            kb.setIndexingStrategy(strategy);
            // wiki/graph 联动
            if (kb.getWikiConfig() == null && strategy.isWikiEnabled()) {
                ObjectMapper m = JsonMappers.lenient();
                kb.setWikiConfig(m.createObjectNode());
            }
            if (kb.getExtractConfig() != null && kb.getExtractConfig().isObject()) {
                ObjectNode ec =
                        (ObjectNode) kb.getExtractConfig();
                ec.put("enabled", strategy.isGraphEnabled());
            }
        }
    }

    public void deleteKnowledgeBase(String id) {
        long kbId = IdCodec.required(id, "knowledge_base_id");
        KnowledgeBase kb = queryService.getById(KnowledgeTenants.tenantId(), kbId);
        if (kb == null) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        // 文档侧交给统一回收用例（软删 + 文件/图片/索引），再做 KB 行本身的软删。
        recycleService.recycleKnowledgeBaseContents(IdCodec.format(kbId));
        kbRepository.softDelete(kbId, now);
        knowledgeRepository.softDeleteByKnowledgeBaseId(kbId, now);
        chunkRepository.softDeleteByKnowledgeBaseId(kbId, now);
        pinRepository.deleteByKnowledgeBaseId(kbId);
        log.info("Knowledge base deleted: {}", id);
    }

    /** per-(user,kb) 幂等切换 */
    public KnowledgeBase togglePin(String id) {
        long kbId = IdCodec.required(id, "knowledge_base_id");
        KnowledgeBase kb = queryService.getById(KnowledgeTenants.tenantId(), kbId);
        if (kb == null) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        String uid = TenantContext.currentUserId();
        long tid = KnowledgeTenants.tenantId();
        UserKbPin existing = pinRepository.findByUserAndKb(tid, uid, kbId);
        if (existing != null) {
            pinRepository.deleteByUserAndKb(tid, uid, kbId);
        } else {
            UserKbPin pin = new UserKbPin();
            pin.setTenantId(tid);
            pin.setUserId(uid);
            pin.setKnowledgeBaseId(kbId);
            pin.setPinnedAt(OffsetDateTime.now(ZoneOffset.UTC));
            pinRepository.insert(pin);
        }
        queryService.fillCounts(kb);
        queryService.fillPin(kb, uid);
        return kb;
    }

    public KnowledgeBase newTarget(long id, long tenantId, Long creatorId) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(id);
        kb.setTenantId(tenantId);
        kb.setCreatorId(creatorId);
        return kb;
    }

    /** 租户上下文里的 user id 是数字串；非数字（系统主体）不记录创建者。 */
    private static Long parseUserId(String uid) {
        try {
            return uid == null || uid.isBlank() ? null : Long.valueOf(uid.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
