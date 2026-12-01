package com.ragagent.retrieval.hybrid;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.modelruntime.api.EmbeddingPort;
import com.ragagent.modelruntime.api.ModelFacts;
import com.ragagent.modelruntime.spi.ModelFactsReader;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.RetrievalCode;
import com.ragagent.retrieval.spi.KnowledgeSearchSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * KB 嵌入模型解析：查询向量现算、多 KB 模型身份键与一致性闸门。
 *
 * <p>身份键按 (模型 ID, KB 属主租户) 去重，跨租户解析在属主租户上下文里做；
 * 同一底层模型跨租户共享时键相同，多库分组才最优。</p>
 */
final class EmbeddingModelResolver {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingModelResolver.class);

    private final KnowledgeSearchSource knowledgeSource;
    private final ModelFactsReader modelFactsPort;
    private final EmbeddingPort embeddingPort;

    EmbeddingModelResolver(KnowledgeSearchSource knowledgeSource, ModelFactsReader modelFactsPort,
                           EmbeddingPort embeddingPort) {
        this.knowledgeSource = knowledgeSource;
        this.modelFactsPort = modelFactsPort;
        this.embeddingPort = embeddingPort;
    }

    /** 为查询文本现算一条嵌入向量（用 KB 绑定的嵌入模型）。 */
    float[] getQueryEmbedding(String kbId, String queryText) {
        KnowledgeBaseSearchFacts kb = knowledgeSource.findSearchFacts(kbId);
        if (kb == null) {
            throw new HybridSearchService.RetrievalException("knowledge base not found");
        }
        ModelFacts model = modelFactsPort.findFacts(kb.embeddingModelId());
        if (model == null) {
            throw new HybridSearchService.RetrievalException(
                    "model not found: " + kb.embeddingModelId());
        }
        try {
            List<float[]> vectors = embeddingPort.embed(model, List.of(queryText));
            if (vectors.isEmpty() || vectors.get(0) == null || vectors.get(0).length == 0) {
                throw new HybridSearchService.RetrievalException("no embedding returned");
            }
            return vectors.get(0);
        } catch (HybridSearchService.RetrievalException e) {
            throw e;
        } catch (Exception e) {
            throw new HybridSearchService.RetrievalException(
                    "embed query text: " + e.getMessage(), e);
        }
    }

    /** 按 (modelID, KB 属主租户) 去重后逐个解析身份键（name + base URL）。 */
    Map<String, String> resolveEmbeddingModelKeys(List<String> kbIds) {
        List<KnowledgeBaseSearchFacts> kbs = new ArrayList<>();
        for (String kbId : kbIds) {
            KnowledgeBaseSearchFacts kb = knowledgeSource.findSearchFacts(kbId);
            if (kb != null) {
                kbs.add(kb);
            }
        }
        return embeddingModelKeys(kbs);
    }

    /** 身份键解析核心（事实已在手时不重复查库，如多 KB 一致性闸门）。 */
    Map<String, String> embeddingModelKeys(List<KnowledgeBaseSearchFacts> kbs) {
        Map<ModelRef, String> resolved = new LinkedHashMap<>();
        Map<String, ModelRef> kbRefs = new HashMap<>();
        for (KnowledgeBaseSearchFacts kb : kbs) {
            ModelRef ref = new ModelRef(kb.embeddingModelId(), kb.tenantId());
            kbRefs.put(kb.id(), ref);
            if (!resolved.containsKey(ref)) {
                resolved.put(ref, resolveModelIdentity(ref));
            }
        }
        Map<String, String> result = new HashMap<>();
        for (KnowledgeBaseSearchFacts kb : kbs) {
            result.put(kb.id(), resolved.get(kbRefs.get(kb.id())));
        }
        return result;
    }

    /** 单个 (modelID, tenantId) 的身份键解析（属主租户上下文；失败回落 modelID）。 */
    private String resolveModelIdentity(ModelRef ref) {
        TenantContextSnapshot prev = TenantContextSnapshot.capture();
        TenantContextSnapshot target = ref.tenantId() != null ? prev.withTenantId(ref.tenantId()) : prev;
        return TenantScope.supply(target, () -> {
            try {
                ModelFacts model = modelFactsPort.findFacts(ref.modelId());
                String baseUrl = model == null ? "" : model.baseUrl();
                return model == null ? ref.modelId() : model.name() + "|" + baseUrl;
            } catch (Exception e) {
                log.warn("ResolveEmbeddingModelKeys: cannot resolve model {} for tenant {}",
                        ref.modelId(), ref.tenantId(), e);
                return ref.modelId();
            }
        });
    }

    /**
     * 多 KB 检索若跨多个嵌入模型身份键则 400——不同嵌入空间的分数没有可比性。
     * 单 KB no-op；解析键为空（wiki-only / graph-only KB 无嵌入模型）豁免。
     */
    void validateSameEmbeddingModel(List<KnowledgeBaseSearchFacts> kbs) {
        if (kbs.size() <= 1) {
            return;
        }
        Map<String, String> keys = embeddingModelKeys(kbs);
        String seen = null;
        for (KnowledgeBaseSearchFacts kb : kbs) {
            String k = keys.get(kb.id());
            if (k == null || k.isEmpty()) {
                // wiki-only / graph-only 豁免：KB 没有嵌入模型。
                continue;
            }
            if (seen == null) {
                seen = k;
                continue;
            }
            if (!k.equals(seen)) {
                log.warn("multi-KB search rejected: embedding models differ, kb_id={}",
                        LogSanitizer.sanitize(kb.id()));
                throw BizException.of(RetrievalCode.EMBEDDING_MODEL_MISMATCH, 400);
            }
        }
    }

    /** 去重键：模型 ID + KB 属主租户。 */
    private record ModelRef(String modelId, Long tenantId) {
    }
}
