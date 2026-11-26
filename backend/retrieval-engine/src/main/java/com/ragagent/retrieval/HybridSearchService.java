package com.ragagent.retrieval;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.config.RetrievalDriverProperties;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.framework.tracing.langfuse.LangfuseManager;
import com.ragagent.framework.tracing.langfuse.Span;
import com.ragagent.llm.api.EmbeddingPort;
import com.ragagent.llm.api.ModelFacts;
import com.ragagent.llm.api.SearchResult;
import com.ragagent.retrieval.api.ChunkSearchGateway;
import com.ragagent.retrieval.api.HybridSearchPort;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.KnowledgeBaseSearchGateway;
import com.ragagent.retrieval.api.KnowledgeDocumentGateway;
import com.ragagent.retrieval.api.ModelFactsPort;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.retrieval.api.TenantStoreOwnership;
import com.ragagent.retrieval.engine.CompositeRetrieveEngine;
import com.ragagent.retrieval.engine.EngineAwareNormalizer;
import com.ragagent.retrieval.engine.EngineTypes;
import com.ragagent.retrieval.engine.EngineTypes.RetrieveParams;
import com.ragagent.retrieval.engine.RetrieveEngineRegistry;
import com.ragagent.retrieval.telemetry.RetrievalObs;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * HybridSearch 执行面：多 KB 检索的 store-group 路由、扇出执行、RRF 融合
 * 与 FAQ 后处理。
 *
 * <h2>store-group 路由</h2>
 * <ul>
 *   <li>KB 按 (vectorStoreId, kb.tenantId) 分组；每组经
 *       {@link com.ragagent.retrieval.engine.RetrieveEngineFactories#createForKb} 解析复合引擎——env-store 组
 *       （vector_store_id NULL）回落租户有效引擎（RETRIEVE_DRIVER），绑定组走
 *       归属校验（跨租户 2200）+ 注册表解析（未注册 2201）。</li>
 *   <li>工厂哨兵按 {@code classifyFactoryError} 映射成 2200/2201 的
 *       {@link BizException}（HTTP 400，store UUID 只进结构化日志）。</li>
 *   <li>单组快速路径直接 {@code engine.retrieve}（零扇出开销，现行主形态）；
 *       多组虚拟线程扇出（并发上限 4、组超时 {@code MULTI_STORE_RETRIEVE_TIMEOUT_SEC}
 *       缺省 30s），all-or-nothing，任一组失败整条检索报 2201。</li>
 *   <li>多组结果跨<b>引擎类型</b>时先过 {@link EngineAwareNormalizer} 归一化再融合
 *       （同引擎保持原刻度）；BM25 分透传。</li>
 *   <li>authorizeKBAccess 在控制器层落地（KnowledgeBaseController 的
 *       kb-permission 段）——服务层不再重复查授予。</li>
 * </ul>
 *
 * <h2>实现说明</h2>
 * <ul>
 *   <li>组序确定（LinkedHashMap 按首见序），结果可复现。</li>
 *   <li>多组扇出的组超时到点即判失败：超时后该组线程自然跑完、结果被丢弃
 *       （仅多绑定店场景可达）。</li>
 *   <li>langfuse span 与部分 INFO 日志不入契约。</li>
 * </ul>
 */
@Service
public class HybridSearchService implements HybridSearchPort {

    private static final Logger log = LoggerFactory.getLogger(HybridSearchService.class);

    /** 检索池上限：over-retrieval 的截断上界。 */
    public static final int MAX_RETRIEVAL_POOL_SIZE = 500;
    /** 检索 TopK 缺省值。 */
    public static final int DEFAULT_RETRIEVAL_TOP_K = 50;
    /** 多组扇出的并发上限。 */
    /** 多组扇出的单组超时缺省值（秒）。 */

    // MatchType 常量（0 起连续编号）。
    public static final int MATCH_EMBEDDING = 0;
    public static final int MATCH_KEYWORDS = 1;
    public static final int MATCH_NEAR_BY_CHUNK = 2;
    public static final int MATCH_HISTORY = 3;
    public static final int MATCH_PARENT_CHUNK = 4;
    public static final int MATCH_RELATION_CHUNK = 5;

    private final KnowledgeBaseSearchGateway kbGateway;
    final KnowledgeDocumentGateway documentGateway;
    final ChunkSearchGateway chunkGateway;
    private final ModelFactsPort modelFactsPort;
    private final TenantConfigLookup tenantConfigLookup;
    private final EmbeddingPort embeddingPort;
    final RetrieveEngineRegistry engineRegistry;

    final HybridFusionService fusionService;
    final HybridResultAssembler resultAssembler;
    final HybridStoreGroupRouter storeGroupRouter;

    public HybridSearchService(KnowledgeBaseSearchGateway kbGateway,
            KnowledgeDocumentGateway documentGateway, ChunkSearchGateway chunkGateway,
            ModelFactsPort modelFactsPort, TenantConfigLookup tenantConfigLookup, EmbeddingPort embeddingPort,
            RetrieveEngineRegistry engineRegistry,
            TenantStoreOwnership storeOwnership, RetrievalDriverProperties driverProperties) {
        this.kbGateway = kbGateway;
        this.documentGateway = documentGateway;
        this.chunkGateway = chunkGateway;
        this.modelFactsPort = modelFactsPort;
        this.tenantConfigLookup = tenantConfigLookup;
        this.embeddingPort = embeddingPort;
        this.engineRegistry = engineRegistry;
        this.storeGroupRouter = new HybridStoreGroupRouter(this, engineRegistry, storeOwnership,
                driverProperties.driver());
        this.fusionService = new HybridFusionService(chunkGateway, storeGroupRouter);
        this.resultAssembler = new HybridResultAssembler(chunkGateway, documentGateway);
    }

    // ── 检索命中（复用引擎仓库的 EngineTypes.IndexWithScore） ────

    /** 检索失败（运行时异常；message 沿用 AppError 文案口径）。 */
    public static final class RetrievalException extends RuntimeException {
        public RetrievalException(String message) {
            super(message);
        }

        public RetrievalException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    // ── storeGroup ──────────────────────────────────────────────────────────

    /**
     * 一组共享 (VectorStore, 属主租户) 的 KB——HybridSearch 的一个扇出单元。
     * BaseParams 组内不可变，TopK 是唯一的逐迭代值（FAQ 迭代路径只改它）。
     */
    static final class StoreGroup {
        /** 绑定的 VectorStore UUID；"" = env-store 组。只进日志，不出现在用户可见文案。 */
        final String storeId;
        /** 拥有该组 KB（与 store）的租户——org-share KB 与请求租户不同，归属校验用它。 */
        final long ownerTenantId;
        final List<String> kbIds;
        final CompositeRetrieveEngine engine;
        final List<RetrieveParams> baseParams;
        int topK;

        StoreGroup(String storeId, long ownerTenantId, List<String> kbIds,
                   CompositeRetrieveEngine engine, List<RetrieveParams> baseParams, int topK) {
            this.storeId = storeId;
            this.ownerTenantId = ownerTenantId;
            this.kbIds = kbIds;
            this.engine = engine;
            this.baseParams = baseParams;
            this.topK = topK;
        }
    }

    // ── 有效引擎解析 ────────────────────────────────────────────────────────
    //    已抽出到 EffectiveEngines：工厂的 env-store 分支与
    //    HybridSearch 的引擎路由用同一份映射表与派发规则。

    // ── 入口 ───────────────────────────────────────────────────────────────

    @Override
    public List<SearchResult> hybridSearch(String id, SearchParams params) {
        if (params.getMatchCount() <= 0) {
            params.setMatchCount(DEFAULT_RETRIEVAL_TOP_K); // normalizedMatchCount
        }
        int matchCount = params.getMatchCount();

        List<String> searchKbIds = params.getKnowledgeBaseIds() != null
                && !params.getKnowledgeBaseIds().isEmpty()
                        ? params.getKnowledgeBaseIds()
                        : List.of(id);

        List<KnowledgeBaseSearchFacts> kbs = new ArrayList<>();
        for (String kbId : searchKbIds) {
            KnowledgeBaseSearchFacts kb = kbGateway.findSearchFacts(kbId);
            if (kb != null) {
                kbs.add(kb);
            }
        }
        if (kbs.isEmpty()) {
            throw new RetrievalException("knowledge base not found");
        }

        // 多 KB 检索的嵌入模型一致性闸门（wiki/graph-only KB 的空键豁免）。
        validateSameEmbeddingModel(kbs);

        KnowledgeBaseSearchFacts primary = pickPrimary(kbs, id);
        if (primary == null) {
            throw new RetrievalException("knowledge base not found");
        }

        // Over-retrieval：每 KB 5x matchCount，下限 DEFAULT_RETRIEVAL_TOP_K，
        // 上限 MAX_RETRIEVAL_POOL_SIZE。
        int overMatchCount = Math.max(matchCount * 5, DEFAULT_RETRIEVAL_TOP_K) * searchKbIds.size();
        overMatchCount = Math.min(overMatchCount, MAX_RETRIEVAL_POOL_SIZE);

        // 查询向量：一次现算，沿 params 下行。
        boolean vectorEnabled = primary.vectorEnabled();
        if ((params.getQueryEmbedding() == null || params.getQueryEmbedding().length == 0)
                && vectorEnabled
                && !primary.embeddingModelId().isEmpty()
                && !params.isDisableVectorMatch()) {
            params.setQueryEmbedding(getQueryEmbedding(primary.id(), params.getQueryText()));
        }

        // 按 (storeID, 属主租户) 分组并解析各组引擎。
        List<StoreGroup> groups = resolveStoreGroups(primary, kbs, params, overMatchCount);
        if (groups.isEmpty() || allBaseParamsEmpty(groups)) {
            // Wiki-only / graph-only 扇出：全部 KB 不可检索 → 空而非错（agent 工具
            // 的多 KB 作用域优雅降级）。
            log.info("No retrievable indexing pipelines across {} KBs", kbs.size());
            return null;
        }

        // retrieve span 包住多存储检索执行段
        //（Input 11 键 / Metadata 4 键；收尾输出走 summarizeRetrieveOutput）
        Map<String, Object> retrieveInput = new LinkedHashMap<>();
        retrieveInput.put("query_text", params.getQueryText());
        retrieveInput.put("kb_ids", searchKbIds);
        retrieveInput.put("knowledge_ids", params.getKnowledgeIds());
        retrieveInput.put("tag_ids", params.getTagIds());
        retrieveInput.put("scope_tag_ids", params.getScopeTagIds());
        retrieveInput.put("match_count", matchCount);
        retrieveInput.put("vector_threshold", params.getVectorThreshold());
        retrieveInput.put("keyword_threshold", params.getKeywordThreshold());
        retrieveInput.put("disable_vector_match", params.isDisableVectorMatch());
        retrieveInput.put("disable_keywords_match", params.isDisableKeywordsMatch());
        retrieveInput.put("group_count", groups.size()); // 组数
        Map<String, Object> retrieveMeta = new LinkedHashMap<>();
        retrieveMeta.put("primary_kb_id", primary.id());
        retrieveMeta.put("primary_kb_type", primary.type());
        retrieveMeta.put("embedding_model_id", primary.embeddingModelId());
        retrieveMeta.put("has_query_embedding",
                params.getQueryEmbedding() != null && params.getQueryEmbedding().length > 0);
        Span retrieveSpan =
                LangfuseManager.get().startSpan(
                        new LangfuseManager.SpanOptions(
                                "retrieve", retrieveInput, retrieveMeta));
        List<EngineTypes.RetrieveResult> results;
        try {
            results = storeGroupRouter.retrieveFromStores(groups);
        } catch (RuntimeException retrieveErr) {
            // 检索失败：span 带错误收尾后再抛出。
            retrieveSpan.finish(null, null, retrieveErr.toString());
            throw retrieveErr;
        }
        retrieveSpan.finish(RetrievalObs.summarizeRetrieveOutput(results),
                null, null);

        if (results.isEmpty() || results.stream().allMatch(r -> r.results().isEmpty())) {
            log.info("No retrievable indexing pipelines across {} KBs", kbs.size());
            return null;
        }

        // 分类：按 **每个 store 的返回列表** 分组保序（RRF 的 rank 是"店内名次"）——
        // 此前先 addAll 成一个大列表，rank 退化成拼接位置，第二个 store 的本地第一名被
        // 系统性降级，且结果随 groups 顺序漂移（交换 KB/store 顺序结果就变）。
        List<List<EngineTypes.IndexWithScore>> vectorStores = new ArrayList<>();
        List<List<EngineTypes.IndexWithScore>> keywordStores = new ArrayList<>();
        for (EngineTypes.RetrieveResult rr : results) {
            if (rr.results().isEmpty()) {
                continue;
            }
            if (EngineTypes.RETRIEVER_VECTOR.equals(rr.retrieverType())) {
                vectorStores.add(rr.results());
            } else {
                keywordStores.add(rr.results());
            }
        }
        if (vectorStores.isEmpty() && keywordStores.isEmpty()) {
            return null;
        }
        var rc = currentRetrievalConfig();
        List<EngineTypes.IndexWithScore> deduped =
                fuseOrDeduplicate(vectorStores, keywordStores, rc);

        // FAQ 后处理（按 storeGroups 扇出——迭代 TopK 对全部绑定店统一生长）。
        deduped = fusionService.applyFaqPostProcessing(primary, deduped, flattenStores(vectorStores),
                groups, params, overMatchCount);

        // 截断到主匹配上限。
        if (deduped.size() > matchCount) {
            deduped = new ArrayList<>(deduped.subList(0, matchCount));
        }

        return processSearchResults(deduped, params.isSkipContextEnrichment());
    }

    /** 为查询文本现算一条嵌入向量（用 KB 绑定的嵌入模型）。 */
    @Override
    public float[] getQueryEmbedding(String kbId, String queryText) {
        KnowledgeBaseSearchFacts kb = kbGateway.findSearchFacts(kbId);
        if (kb == null) {
            throw new RetrievalException("knowledge base not found");
        }
        ModelFacts model = modelFactsPort.findFacts(kb.embeddingModelId());
        if (model == null) {
            throw new RetrievalException("model not found: " + kb.embeddingModelId());
        }
        try {
            List<float[]> vectors = embeddingPort.embed(model, List.of(queryText));
            if (vectors.isEmpty() || vectors.get(0) == null || vectors.get(0).length == 0) {
                throw new RetrievalException("no embedding returned");
            }
            return vectors.get(0);
        } catch (RetrievalException e) {
            throw e;
        } catch (Exception e) {
            throw new RetrievalException("embed query text: " + e.getMessage(), e);
        }
    }

    /** 去重键：模型 ID + KB 属主租户。 */
    private record ModelRef(String modelId, Long tenantId) {
    }

    /**
     * 按 (modelID, KB 属主租户) 去重后逐个解析身份键（name + base URL）——
     * 跨租户的模型解析在<b>属主租户</b>上下文里做，同一个
     * 底层模型跨租户共享时键相同，多库分组才最优。解析失败回落 modelID。
     */
    @Override
    public Map<String, String> resolveEmbeddingModelKeys(List<String> kbIds) {
        List<KnowledgeBaseSearchFacts> kbs = new ArrayList<>();
        for (String kbId : kbIds) {
            KnowledgeBaseSearchFacts kb = kbGateway.findSearchFacts(kbId);
            if (kb != null) {
                kbs.add(kb);
            }
        }
        return embeddingModelKeys(kbs);
    }

    /** 身份键解析核心（事实已在手时不重复查库，如多 KB 一致性闸门）。 */
    private Map<String, String> embeddingModelKeys(List<KnowledgeBaseSearchFacts> kbs) {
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
    private void validateSameEmbeddingModel(List<KnowledgeBaseSearchFacts> kbs) {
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
                throw new BizException(AppError.badRequest(
                        "selected knowledge bases use different embedding models; "
                                + "multi-KB search requires every knowledge base to share a single "
                                + "embedding model"));
            }
        }
    }


    private List<StoreGroup> resolveStoreGroups(KnowledgeBaseSearchFacts primary, List<KnowledgeBaseSearchFacts> kbs,
                                                SearchParams params, int matchCount) {
        return storeGroupRouter.resolveStoreGroups(primary, kbs, params, matchCount);
    }

    // ── 检索参数构建 ───────────────────────────────────────────────────────

    /**
     * 构建一个 store 组的基础检索参数。FAQ/文档分流是<b>逐 KB</b> 属性（kb.Type），
     * 不看主 KB；引擎的 {@code SupportRetriever} 决定该组要不要发对应类型。
     */
    List<RetrieveParams> buildRetrievalParams(CompositeRetrieveEngine engine,
                                                      KnowledgeBaseSearchFacts primary,
                                                      List<KnowledgeBaseSearchFacts> groupKbs,
                                                      SearchParams params, int matchCount) {
        List<RetrieveParams> retrieveParams = new ArrayList<>();

        List<String> faqVectorKbIds = new ArrayList<>();
        List<String> docVectorKbIds = new ArrayList<>();
        List<String> docKeywordKbIds = new ArrayList<>();
        for (KnowledgeBaseSearchFacts kb : groupKbs) {
            boolean kbVector = kb.vectorEnabled();
            boolean kbKeyword = kb.keywordEnabled();
            if (kbVector && !kb.embeddingModelId().isEmpty()) {
                if ("faq".equals(kb.type())) {
                    faqVectorKbIds.add(kb.id());
                } else {
                    docVectorKbIds.add(kb.id());
                }
            }
            // FAQ KB 只走 FAQ 向量索引、没有关键词索引；仅文档型 KB 参与关键词检索。
            if (kbKeyword && !"faq".equals(kb.type())) {
                docKeywordKbIds.add(kb.id());
            }
        }

        if (engine.supportRetriever(EngineTypes.RETRIEVER_VECTOR) && !params.isDisableVectorMatch()
                && (!faqVectorKbIds.isEmpty() || !docVectorKbIds.isEmpty())) {
            float[] embedding = params.getQueryEmbedding() != null
                    && params.getQueryEmbedding().length > 0
                            ? params.getQueryEmbedding()
                            : getQueryEmbedding(primary.id(), params.getQueryText());
            // 文档 KB 用默认向量索引；FAQ KB 用 FAQ 索引——各组一份参数，各查各的索引。
            if (!docVectorKbIds.isEmpty()) {
                retrieveParams.add(vectorParams(params, docVectorKbIds, embedding, matchCount, ""));
            }
            if (!faqVectorKbIds.isEmpty()) {
                retrieveParams.add(vectorParams(params, faqVectorKbIds, embedding, matchCount,
                        "faq"));
            }
        }

        if (engine.supportRetriever(EngineTypes.RETRIEVER_KEYWORDS) && !params.isDisableKeywordsMatch()
                && !docKeywordKbIds.isEmpty()) {
            RetrieveParams p = new RetrieveParams();
            p.query = params.getQueryText();
            p.knowledgeBaseIds = docKeywordKbIds;
            p.topK = matchCount;
            p.threshold = params.getKeywordThreshold();
            p.retrieverType = EngineTypes.RETRIEVER_KEYWORDS;
            p.knowledgeIds = params.getKnowledgeIds();
            p.tagIds = params.getTagIds();
            retrieveParams.add(p);
        }
        return retrieveParams;
    }

    private static RetrieveParams vectorParams(SearchParams params, List<String> kbIds,
                                               float[] embedding, int matchCount,
                                               String knowledgeType) {
        RetrieveParams p = new RetrieveParams();
        p.query = params.getQueryText();
        p.embedding = embedding;
        p.knowledgeBaseIds = kbIds;
        p.topK = matchCount;
        p.threshold = params.getVectorThreshold();
        p.retrieverType = EngineTypes.RETRIEVER_VECTOR;
        p.knowledgeIds = params.getKnowledgeIds();
        p.tagIds = params.getTagIds();
        p.knowledgeType = knowledgeType;
        return p;
    }

    /** 所有组的基础检索参数都为空（无可检索管道）。 */
    private static boolean allBaseParamsEmpty(List<StoreGroup> groups) {
        for (StoreGroup g : groups) {
            if (!g.baseParams.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    // ── 扇出执行 ───────────────────────────────────────────────────────────







    /**
     * 引擎结果 → 既有 pg 形态（IndexHit）。下游融合/FAQ/富化代码按 pg 形态写就且已被
     * golden 锁定——在扇出出口做一次逐字段拷贝，下游零改动。
     */

    private static KnowledgeBaseSearchFacts pickPrimary(List<KnowledgeBaseSearchFacts> kbs, String id) {
        for (KnowledgeBaseSearchFacts kb : kbs) {
            if (kb.id().equals(id)) {
                return kb;
            }
        }
        return null;
    }

    JsonNode currentRetrieverEngines() {
        Long tid = TenantContext.currentTenantId();
        try {
            return JsonMappers.toJsonNode(tid == null ? null : tenantConfigLookup.retrieverEngines(tid));
        } catch (Exception e) {
            return null;
        }
    }

    private RetrievalConfigView currentRetrievalConfig() {
        try {
            Long tid = TenantContext.currentTenantId();
            JsonNode node = JsonMappers.toJsonNode(tid == null ? null : tenantConfigLookup.retrievalConfig(tid));
            if (node == null) {
                return RetrievalConfigView.DEFAULTS;
            }
            return new RetrievalConfigView(
                    node.path("rrfK").asInt(0),
                    node.path("rrfVectorWeight").asDouble(0),
                    node.path("rrfKeywordWeight").asDouble(0));
        } catch (Exception e) {
            return RetrievalConfigView.DEFAULTS;
        }
    }

    record RetrievalConfigView(int rrfK, double rrfVectorWeight, double rrfKeywordWeight) {
        static final RetrievalConfigView DEFAULTS = new RetrievalConfigView(60, 0.7, 0.3);

        int effectiveRrfK() {
            return rrfK <= 0 ? 60 : rrfK;
        }

        double effectiveVectorWeight() {
            if (rrfVectorWeight == 0 && rrfKeywordWeight == 0) {
                return 0.7;
            }
            return rrfVectorWeight <= 0 ? 0.7 : rrfVectorWeight;
        }

        double effectiveKeywordWeight() {
            if (rrfVectorWeight == 0 && rrfKeywordWeight == 0) {
                return 0.3;
            }
            return rrfKeywordWeight <= 0 ? 0.3 : rrfKeywordWeight;
        }
    }
    static List<EngineTypes.IndexWithScore> fuseOrDeduplicate(
            List<List<EngineTypes.IndexWithScore>> vectorStores,
            List<List<EngineTypes.IndexWithScore>> keywordStores, RetrievalConfigView rc) {
        return HybridFusionService.fuseOrDeduplicate(vectorStores, keywordStores, rc);
    }

    /** 展平店内列表（FAQ 后处理等按扁平向量命中工作的既有接口用）。 */
    static List<EngineTypes.IndexWithScore> flattenStores(
            List<List<EngineTypes.IndexWithScore>> stores) {
        List<EngineTypes.IndexWithScore> flat = new ArrayList<>();
        for (List<EngineTypes.IndexWithScore> store : stores) {
            flat.addAll(store);
        }
        return flat;
    }



    private List<SearchResult> processSearchResults(
            List<EngineTypes.IndexWithScore> chunks, boolean skipEnrichment) {
        return resultAssembler.processSearchResults(chunks, skipEnrichment);
    }

}
