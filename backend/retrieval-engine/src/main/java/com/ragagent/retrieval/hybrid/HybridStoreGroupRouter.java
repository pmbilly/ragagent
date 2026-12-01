package com.ragagent.retrieval.hybrid;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.RetrievalCode;
import com.ragagent.retrieval.api.RetrieveEngineException;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.retrieval.api.TenantStoreOwnership;
import com.ragagent.retrieval.config.RetrievalEnvLookup;
import com.ragagent.retrieval.engine.CompositeRetrieveEngine;
import com.ragagent.retrieval.engine.EffectiveEngines;
import com.ragagent.retrieval.engine.EngineAwareNormalizer;
import com.ragagent.retrieval.engine.EngineTypes;
import com.ragagent.retrieval.engine.EngineTypes.RetrieveParams;
import com.ragagent.retrieval.engine.EngineTypes.RetrieveResult;
import com.ragagent.retrieval.engine.RetrieveEngineFactories;
import com.ragagent.retrieval.engine.RetrieveEngineRegistry;
import com.ragagent.retrieval.engine.RetrieverEngineParams;
import com.ragagent.retrieval.hybrid.HybridSearchService.StoreGroup;
import com.ragagent.retrieval.spi.RetrievalDriverRef;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * HybridSearch 的 store-group 解析簇：KB 按 (vectorStoreId, 属主租户) 分桶、逐组经工厂
 * 解析复合引擎并构建基础检索参数；工厂哨兵映射 2200/2201（store UUID 不泄漏给用户）。
 */
final class HybridStoreGroupRouter {

    static final int MULTI_STORE_FANOUT_LIMIT = 4;
    static final long MULTI_STORE_RETRIEVE_TIMEOUT_SEC_DEFAULT = 30;


    private static final Logger log = LoggerFactory.getLogger(HybridStoreGroupRouter.class);

    /** 窄口：按当前租户取有效引擎（本类不持有宿主）。 */
    @FunctionalInterface
    interface RetrieverEnginesReader {
        List<RetrievalDriverRef> current();
    }

    /** 窄口：组内基础检索参数构建（原方法在 HybridSearchService）。 */
    @FunctionalInterface
    interface RetrievalParamsBuilder {
        List<RetrieveParams> build(CompositeRetrieveEngine engine, KnowledgeBaseSearchFacts primary,
                                   List<KnowledgeBaseSearchFacts> groupKbs, SearchParams params,
                                   int matchCount);
    }

    private final RetrieveEngineRegistry engineRegistry;

    private final TenantStoreOwnership storeOwnership;

    /** RETRIEVE_DRIVER 原始串（由调用方注入，本类不读进程环境）。 */
    private final String retrieveDriver;

    private final RetrieverEnginesReader retrieverEngines;

    private final RetrievalParamsBuilder paramsBuilder;

    HybridStoreGroupRouter(RetrieveEngineRegistry engineRegistry,
            TenantStoreOwnership storeOwnership, String retrieveDriver,
            RetrieverEnginesReader retrieverEngines, RetrievalParamsBuilder paramsBuilder) {
        this.engineRegistry = engineRegistry;
        this.storeOwnership = storeOwnership;
        this.retrieveDriver = retrieveDriver;
        this.retrieverEngines = retrieverEngines;
        this.paramsBuilder = paramsBuilder;
    }

    /**
     * KB 按 (vectorStoreId, kb.tenantId) 分桶，逐组经工厂解析复合引擎并构建
     * 基础检索参数。桶序 = KB 首见序（确定序）。
     */
    List<StoreGroup> resolveStoreGroups(KnowledgeBaseSearchFacts primary, List<KnowledgeBaseSearchFacts> kbs,
                                                SearchParams params, int matchCount) {
        Map<String, List<KnowledgeBaseSearchFacts>> buckets = new LinkedHashMap<>();
        for (KnowledgeBaseSearchFacts kb : kbs) {
            String sid = kb.vectorStoreId() == null ? "" : kb.vectorStoreId();
            long tid = kb.tenantId() == null ? 0L : kb.tenantId();
            buckets.computeIfAbsent(sid + ":" + tid, key -> new ArrayList<>()).add(kb);
        }

        // env-store 组的租户有效引擎：按当前租户解析；引擎列表为空 =
        // RETRIEVE_DRIVER 未配置 = 检索全关。
        List<RetrieverEngineParams> tenantEngines =
                EffectiveEngines.of(retrieverEngines.current(), retrieveDriver);

        List<StoreGroup> groups = new ArrayList<>(buckets.size());
        for (List<KnowledgeBaseSearchFacts> groupKbs : buckets.values()) {
            KnowledgeBaseSearchFacts first = groupKbs.get(0);
            String storeId = first.vectorStoreId() == null ? "" : first.vectorStoreId();
            long ownerTenantId = first.tenantId() == null ? 0L : first.tenantId();
            CompositeRetrieveEngine engine;
            try {
                engine = RetrieveEngineFactories.createForKb(engineRegistry, storeOwnership,
                        ownerTenantId, storeId, tenantEngines);
            } catch (RuntimeException e) {
                throw classifyFactoryError(e, ownerTenantId, storeId);
            }
            List<RetrieveParams> baseParams =
                    paramsBuilder.build(engine, primary, groupKbs, params, matchCount);
            List<String> ids = new ArrayList<>(groupKbs.size());
            for (KnowledgeBaseSearchFacts kb : groupKbs) {
                ids.add(kb.id());
            }
            groups.add(new StoreGroup(storeId, ownerTenantId, ids, engine, baseParams, matchCount));
        }
        return groups;
    }

    /**
     * 工厂哨兵 → 2200/2201 业务码，不向用户泄漏 store UUID
     * （UUID 只进结构化日志，经 sanitizer）。
     */
    static BizException classifyFactoryError(RuntimeException err, long tenantId,
                                                     String storeId) {
        log.warn("resolve store engine failed: tenant_id={} store_id={} reason={}", tenantId, LogSanitizer.sanitize(storeId), "resolve store engine", err);
        if (err instanceof RetrieveEngineException e) {
            switch (e.kind()) {
                case VECTOR_STORE_FORBIDDEN:
                    return BizException.of(RetrievalCode.STORE_BINDING_UNAVAILABLE, 400);
                case VECTOR_STORE_NOT_FOUND:
                case VECTOR_STORE_UNAVAILABLE:
                    return vectorStoreUnavailable();
                case ENGINE_TYPE_UNSUPPORTED:
                    return BizException.of(RetrievalCode.ENGINE_TYPE_UNSUPPORTED, 400);
                case TENANT_INFO_MISSING:
                    return BizException.of(RetrievalCode.TENANT_CONTEXT_MISSING, 400);
                default:
                    break;
            }
        }
        // 解析超时也报 2201（绑定没问题，重试可能成功）；
        // 其余错误原样上抛（handler 折 500 原文）。
        if (RetrieveEngineException.isCancellation(err)) {
            return vectorStoreUnavailable();
        }
        if (err instanceof BizException biz) {
            return biz;
        }
        return vectorRetrievalFailed(err);
    }


    static BizException vectorStoreUnavailable() {
        return BizException.of(RetrievalCode.STORE_UNAVAILABLE, 400);
    }

    private static BizException vectorRetrievalFailed(RuntimeException err) {
        log.warn("vector retrieval failed", err);
        return BizException.of(RetrievalCode.INTERNAL, 500);
    }

    // ── 组检索扇出（自 HybridSearchService 迁入：实现只依赖 StoreGroup 与静态工具） ──

    /**
     * 单组直接 Retrieve（快速路径，现行主形态）；
     * 多组虚拟线程扇出（上限 {@link #MULTI_STORE_FANOUT_LIMIT}、组超时），all-or-nothing。
     * 结果跨引擎类型时先过 {@link EngineAwareNormalizer}（同引擎保持原刻度）。
     * 包内可见供测试（StoreGroup 同包）。
     */
    List<RetrieveResult> retrieveFromStores(List<StoreGroup> groups) {
        if (groups.isEmpty()) {
            return new ArrayList<>();
        }
        if (groups.size() == 1) {
            try {
                return groups.get(0).engine.retrieve(paramsWithTopK(groups.get(0)));
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                // 引擎口的受检异常——原样冒给调用方。
                throw new IllegalStateException(String.valueOf(e.getMessage()), e);
            }
        }

        long timeoutSec = multiStoreRetrieveTimeout();
        Semaphore limit = new Semaphore(MULTI_STORE_FANOUT_LIMIT);
        List<CompletableFuture<List<RetrieveResult>>> futures = new ArrayList<>(groups.size());
        for (StoreGroup grp : groups) {
            CompletableFuture<List<RetrieveResult>> future = new CompletableFuture<>();
            futures.add(future);
            Thread.ofVirtual().start(() -> {
                try {
                    limit.acquire();
                    try {
                        future.complete(grp.engine.retrieve(paramsWithTopK(grp)));
                    } finally {
                        limit.release();
                    }
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        }

        List<RetrieveResult> all = new ArrayList<>();
        RuntimeException failure = null;
        for (int i = 0; i < futures.size(); i++) {
            StoreGroup grp = groups.get(i);
            try {
                all.addAll(futures.get(i).get(timeoutSec, TimeUnit.SECONDS));
            } catch (TimeoutException e) {
                log.warn("multi-store retrieve failed: tenant_id={} kb_count={} store_kind={} err={}",
                        grp.ownerTenantId, grp.kbIds.size(), storeKindLabel(grp.storeId),
                        "group timeout after " + timeoutSec + "s");
                failure = failure == null
                        ? new RuntimeException("store group retrieve: timed out") : failure;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure = failure == null
                        ? new RuntimeException("store group retrieve: interrupted") : failure;
            } catch (Exception e) {
                log.warn("multi-store retrieve failed: tenant_id={} kb_count={} store_kind={}", grp.ownerTenantId, grp.kbIds.size(), storeKindLabel(grp.storeId), e);
                failure = failure == null
                        ? new RuntimeException("store group retrieve: " + e.getMessage(), e) : failure;
            }
        }
        if (failure != null) {
            // 任何一组失败整条检索塌成 2201（内部原因只在结构化日志里）。
            throw vectorStoreUnavailableStoreFailure();
        }

        // 结果跨 >1 个引擎类型才归一化（hasMixedEngineTypes）。
        if (hasMixedEngineTypes(all)) {
            Set<String> seenUnknown = new HashSet<>();
            for (RetrieveResult rr : all) {
                for (EngineTypes.IndexWithScore hit : rr.results()) {
                    hit.score = EngineAwareNormalizer.INSTANCE.normalize(
                            hit.score, rr.retrieverType(), rr.retrieverEngineType());
                }
                if (!isKnownEngineType(rr.retrieverEngineType())
                        && seenUnknown.add(rr.retrieverEngineType())) {
                    log.warn("score normalizer: unknown engine type, applying clamp01 fallback: "
                            + "engine_type={}", LogSanitizer.sanitize(
                                    rr.retrieverEngineType()));
                }
            }
        }
        return all;
    }


    /**
     * BaseParams 不可变，TopK 在调用时才覆写——每次重建新列表，
     * FAQ 迭代对 TopK 的变更不会被并发读取方观察到。
     */
    private static List<RetrieveParams> paramsWithTopK(StoreGroup group) {
        List<RetrieveParams> out = new ArrayList<>(group.baseParams.size());
        for (RetrieveParams p : group.baseParams) {
            RetrieveParams copy = new RetrieveParams();
            copy.query = p.query;
            copy.embedding = p.embedding;
            copy.knowledgeBaseIds = p.knowledgeBaseIds;
            copy.knowledgeIds = p.knowledgeIds;
            copy.tagIds = p.tagIds;
            copy.excludeKnowledgeIds = p.excludeKnowledgeIds;
            copy.excludeChunkIds = p.excludeChunkIds;
            copy.topK = group.topK;
            copy.threshold = p.threshold;
            copy.knowledgeType = p.knowledgeType;
            copy.additionalParams = p.additionalParams;
            copy.retrieverType = p.retrieverType;
            out.add(copy);
        }
        return out;
    }

    /**
     * 读 MULTI_STORE_RETRIEVE_TIMEOUT_SEC，缺省/解析
     * 失败/非正值一律回落 30s。
     */
    static long multiStoreRetrieveTimeout() {
        String raw = RetrievalEnvLookup.get("MULTI_STORE_RETRIEVE_TIMEOUT_SEC");
        if (raw == null || raw.isEmpty()) {
            return MULTI_STORE_RETRIEVE_TIMEOUT_SEC_DEFAULT;
        }
        try {
            long n = Long.parseLong(raw.trim());
            if (n <= 0) {
                return MULTI_STORE_RETRIEVE_TIMEOUT_SEC_DEFAULT;
            }
            return n;
        } catch (NumberFormatException e) {
            return MULTI_STORE_RETRIEVE_TIMEOUT_SEC_DEFAULT;
        }
    }

    /** 日志里只报 "env" / "bound"，不回显 store UUID。 */
    static String storeKindLabel(String storeId) {
        return storeId == null || storeId.isEmpty() ? "env" : "bound";
    }
    private static BizException vectorStoreUnavailableStoreFailure() {
        return BizException.of(RetrievalCode.STORE_RETRIEVAL_FAILED, 400);
    }


    /** 结果跨 2+ 个引擎类型（空值自成一类）。 */
    static boolean hasMixedEngineTypes(List<RetrieveResult> results) {
        if (results == null || results.size() < 2) {
            return false;
        }
        String first = results.get(0).retrieverEngineType();
        for (RetrieveResult r : results.subList(1, results.size())) {
            if (!Objects.equals(r.retrieverEngineType(), first)) {
                return true;
            }
        }
        return false;
    }

    /**
     * isKnownEngineType：EngineAwareNormalizer 有硬编码归一条目的引擎类型
     * （含两个仅兼容保留的遗留类型值）。未知类型由调用方按请求去重 WARN。
     */
    static boolean isKnownEngineType(String t) {
        return EngineTypes.ENGINE_ELASTICSEARCH.equals(t) || "elastic_faiss".equals(t)
                || EngineTypes.ENGINE_OPENSEARCH.equals(t) || EngineTypes.ENGINE_MILVUS.equals(t)
                || EngineTypes.ENGINE_POSTGRES.equals(t) || EngineTypes.ENGINE_QDRANT.equals(t)
                || EngineTypes.ENGINE_WEAVIATE.equals(t) || "infinity".equals(t)
                || EngineTypes.ENGINE_TENCENT_VECTORDB.equals(t) || EngineTypes.ENGINE_DORIS.equals(t)
                || EngineTypes.ENGINE_SQLITE.equals(t);
    }
}
