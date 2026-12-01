package com.ragagent.knowledge.service.base;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeBaseIndexingStrategy;
import com.ragagent.knowledge.domain.KnowledgeTenants;
import com.ragagent.retrieval.api.IndexEngineResolver;
import com.ragagent.retrieval.api.RetrieveEngineException;
import com.ragagent.storage.api.StorageBackendPort;
import com.ragagent.storage.api.StorageBackendView;
import com.ragagent.storage.api.StorageEnvLookup;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * KB 模型、向量与存储绑定：创建/克隆时的默认值链与绑定校验。
 *
 * <p>默认值链保持原顺序：
 * {@code ensureDefaults → applyTenantDefaultStorageProvider → applyAndValidateStorageBackend →
 * normalizeVectorStoreId → validateVectorStoreBinding}。</p>
 */
@Component
public class KnowledgeBaseBindingService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseBindingService.class);

    private final StorageBackendPort storageBackendPort;
    private final TenantConfigLookup tenantConfigLookup;
    private final IndexEngineResolver indexEngineResolver;

    public KnowledgeBaseBindingService(StorageBackendPort storageBackendPort,
                                       TenantConfigLookup tenantConfigLookup,
                                       IndexEngineResolver indexEngineResolver) {
        this.storageBackendPort = storageBackendPort;
        this.tenantConfigLookup = tenantConfigLookup;
        this.indexEngineResolver = indexEngineResolver;
    }

    /** 创建链的绑定准备：默认值 → 租户存储默认 → 后端校验 → 向量库绑定校验。 */
    public void prepareForCreate(KnowledgeBase kb) {
        ensureDefaults(kb);
        // 下面两行是 null → "" 规整：setter 承担归一，读回再写回即完成（非冗余赋值）
        kb.setEmbeddingModelId(kb.getEmbeddingModelId());
        kb.setSummaryModelId(kb.getSummaryModelId());
        applyTenantDefaultStorageProvider(kb);
        applyAndValidateStorageBackend(kb);
        kb.normalizeVectorStoreId();
        // vector_store_id 绑定校验
        if (kb.hasVectorStore()) {
            validateVectorStoreBinding(KnowledgeTenants.tenantId(), kb.getVectorStoreId());
        }
    }

    /**
     * 走
     * {@code retriever.VerifyBinding} 让归属 + 注册表哨兵层级保持单源。服务层负责：
     * ①畸形 UUID 快拒（省一次 DB 往返，也挡 "' OR 1=1 --" 式类型混淆输入）；②哨兵 →
     * 用户可见的 2200/2201 文案（不含 store UUID——UUID 只进结构化日志，经 sanitizer）。
     */
    public void validateVectorStoreBinding(long tenantId, String storeId) {
        String sanitized = LogSanitizer.sanitize(storeId);
        try {
            UUID.fromString(storeId);
        } catch (IllegalArgumentException e) {
            log.warn("[kb.create] vector store id is not a valid UUID: tenant_id={} store_id={}",
                    tenantId, sanitized);
            throw BizException.of(KnowledgeCode.VECTOR_STORE_BINDING_INVALID, 400);
        }
        try {
            indexEngineResolver.verifyBinding(tenantId, storeId);
        } catch (RuntimeException err) {
            if (err instanceof RetrieveEngineException re) {
                switch (re.kind()) {
                    case VECTOR_STORE_FORBIDDEN:
                        log.warn("[kb.create] vector store not owned by tenant: tenant_id={} "
                                + "store_id={}", tenantId, sanitized);
                        throw BizException.of(KnowledgeCode.VECTOR_STORE_BINDING_INVALID, 400);
                    case VECTOR_STORE_NOT_FOUND:
                    case VECTOR_STORE_UNAVAILABLE:
                        log.info("[kb.create] vector store currently unavailable: tenant_id={} "
                                + "store_id={}", tenantId, sanitized);
                        throw BizException.of(KnowledgeCode.VECTOR_STORE_UNAVAILABLE, 400);
                    case ENGINE_TYPE_UNSUPPORTED:
                        log.warn("[kb.create] unsupported engine type: tenant_id={} store_id={}",
                                tenantId, sanitized);
                        throw BizException.of(KnowledgeCode.ENGINE_TYPE_UNSUPPORTED, 400);
                    default:
                        break;
                }
            }
            if (RetrieveEngineException.isCancellation(err)) {
                throw err;
            }
            log.error("[kb.create] binding verification failed: tenant_id={} store_id={}", tenantId, sanitized, err);
            throw BizException.of(KnowledgeCode.VECTOR_STORE_VERIFY_FAILED, 500);
        }
    }

    public static void ensureDefaults(KnowledgeBase kb) {
        if (kb.getType().isEmpty()) {
            kb.setType("document");
        }
        if (!"faq".equals(kb.getType())) {
            kb.setFaqConfig(null);
        }
        if (!"document".equals(kb.getType())) {
            kb.setAutoTagConfig(null);
        }
        // IndexingStrategy 零值 → 默认（vector+keyword）
        if (kb.getIndexingStrategy().allIndexingDisabled()) {
            kb.setIndexingStrategy(KnowledgeBaseIndexingStrategy.defaultStrategy());
        }
        // legacy ExtractConfig.Enabled → GraphEnabled 同步
        if (kb.getExtractConfig() != null && kb.getExtractConfig().path("enabled").asBoolean(false)
                && !kb.getIndexingStrategy().isGraphEnabled()) {
            kb.getIndexingStrategy().setGraphEnabled(true);
        }
    }

    /** 租户默认 → allow-list 首个 */
    private void applyTenantDefaultStorageProvider(KnowledgeBase kb) {
        if (!kb.getStorageProvider().isEmpty()) {
            return;
        }
        String provider = "";
        var storageView = tenantConfigLookup.storageView(KnowledgeTenants.tenantId());
        JsonNode storageEngine = storageView == null ? null
                : JsonMappers.toJsonNode(storageView.storageEngineConfig());
        if (storageEngine != null && storageEngine.path("defaultProvider").isTextual()) {
            provider = storageEngine.path("defaultProvider").asText().toLowerCase().trim();
        }
        if (provider.isEmpty() || !isStorageAllowed(provider)) {
            provider = firstAllowedStorage();
        }
        if (provider.isEmpty()) {
            return;
        }
        kb.setStorageProvider(provider);
    }

    /** STORAGE_ALLOW_LIST env（默认仅 local） */
    static boolean isStorageAllowed(String provider) {
        String raw = StorageEnvLookup.get("STORAGE_ALLOW_LIST");
        if (raw == null || raw.isBlank()) {
            return "local".equals(provider);
        }
        for (String p : raw.split(",")) {
            if (p.trim().equalsIgnoreCase(provider)) {
                return true;
            }
        }
        return false;
    }

    static String firstAllowedStorage() {
        String raw = StorageEnvLookup.get("STORAGE_ALLOW_LIST");
        if (raw == null || raw.isBlank()) {
            return "local";
        }
        for (String p : raw.split(",")) {
            if (!p.trim().isEmpty()) {
                return p.trim().toLowerCase();
            }
        }
        return "";
    }

    /**
     * 显式 id → 租户默认 → provider legacy alias；命中则写回 storageBackendId+provider。
     */
    private void applyAndValidateStorageBackend(KnowledgeBase kb) {
        var storageView = tenantConfigLookup.storageView(KnowledgeTenants.tenantId());
        if (storageView == null) {
            throw BizException.of(KnowledgeCode.WORKSPACE_CONTEXT_MISSING, 400);
        }
        String id = kb.getStorageBackendId() == null ? "" : kb.getStorageBackendId().trim();
        if (id.isEmpty() && storageView.defaultStorageBackendId() != null
                && !storageView.defaultStorageBackendId().trim().isEmpty()) {
            id = storageView.defaultStorageBackendId().trim();
        }
        StorageBackendView backend = null;
        if (!id.isEmpty()) {
            backend = storageBackendPort.findById(KnowledgeTenants.tenantId(), id);
            if (backend == null) {
                throw BizException.of(KnowledgeCode.STORAGE_BACKEND_UNAVAILABLE, 400);
            }
        } else {
            String provider = kb.getStorageProvider();
            if (!provider.isEmpty()) {
                backend = storageBackendPort.findActiveLegacyAliasByProvider(
                        KnowledgeTenants.tenantId(), provider);
            }
        }
        if (backend == null) {
            return;
        }
        kb.setStorageBackendId(backend.getId());
        kb.setStorageProvider(backend.getProvider());
    }
}
