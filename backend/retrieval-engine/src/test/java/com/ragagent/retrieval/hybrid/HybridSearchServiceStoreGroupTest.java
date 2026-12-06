package com.ragagent.retrieval.hybrid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ragagent.framework.config.RetrievalDriverProperties;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.modelruntime.api.EmbeddingPort;
import com.ragagent.modelruntime.api.ModelFacts;
import com.ragagent.modelruntime.spi.ModelFactsReader;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.RetrievalCode;
import com.ragagent.retrieval.api.RetrieveEngineException;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.retrieval.api.TenantStoreOwnership;
import com.ragagent.retrieval.engine.CompositeRetrieveEngine;
import com.ragagent.retrieval.engine.EngineTypes;
import com.ragagent.retrieval.engine.EngineTypes.IndexWithScore;
import com.ragagent.retrieval.engine.EngineTypes.RetrieveParams;
import com.ragagent.retrieval.engine.EngineTypes.RetrieveResult;
import com.ragagent.retrieval.engine.KeywordsVectorHybridRetrieveEngineService;
import com.ragagent.retrieval.engine.RetrieveEngineRegistry;
import com.ragagent.retrieval.engine.RetrieveEngineRepository;
import com.ragagent.retrieval.engine.RetrieveEngineService;
import com.ragagent.retrieval.engine.RetrieverEngineParams;
import com.ragagent.retrieval.spi.KnowledgeSearchSource;
import com.ragagent.retrieval.spi.TenantRetrievalSettings;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * store-group 面钉子：工厂哨兵 → store 绑定不可用/不可达的分类映射、多 KB 嵌入模型一致性闸门、
 * 跨引擎类型判定、TopK 覆写不回写 BaseParams、多组扇出的 all-or-nothing。
 *
 * <p>绑 store 的错误路径用 {@code disableVectorMatch=true} 绕开查询向量预计算——
 * 次序不变量：向量预计算先于 store-group 解析，向量开启且模型缺失时先报 embed 错，
 * 测试改走不触发预计算的门。</p>
 */
class HybridSearchServiceStoreGroupTest {

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(RetrievalCode.class, RetrievalCode.values());
    }

    private static final long TENANT = 10002L;

    private KnowledgeSearchSource knowledgeSource;
    private ModelFactsReader modelFactsPort;
    private TenantRetrievalSettings tenantService;
    private EmbeddingPort embeddingPort;
    private RetrieveEngineRegistry registry;
    private TenantStoreOwnership ownership;
    private HybridSearchService service;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT, TenantContext.webUserPrincipal("u-1"), "owner",
                false, "u-1", false);
        knowledgeSource = mock(KnowledgeSearchSource.class);
        modelFactsPort = mock(ModelFactsReader.class);
        tenantService = mock(TenantRetrievalSettings.class);
        embeddingPort = mock(EmbeddingPort.class);
        registry = mock(RetrieveEngineRegistry.class);
        ownership = mock(TenantStoreOwnership.class);
        service = new HybridSearchService(knowledgeSource, modelFactsPort,
                tenantService, embeddingPort, registry, ownership,
                new RetrievalDriverProperties(null)); // 未配置驱动 → 有效引擎为空
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private KnowledgeBaseSearchFacts kb(String id, String vectorStoreId,
                                        String embeddingModelId) {
        return new KnowledgeBaseSearchFacts(id, TENANT, "document", embeddingModelId, vectorStoreId,
                true, true);
    }

    /** 零策略（vector+keyword 全关）的 KB——BaseParams 恒空，与引擎注册状态解耦。 */
    private KnowledgeBaseSearchFacts zeroStrategyKb(String id, String embeddingModelId) {
        return new KnowledgeBaseSearchFacts(id, TENANT, "document", embeddingModelId, null,
                false, false);
    }

    private ModelFacts facts(String name) {
        return new ModelFacts("id-" + name, name, "http://model-host/v1", "k");
    }

    private SearchParams params(String... kbIds) {
        SearchParams p = new SearchParams();
        p.setQueryText("q");
        // 绕开查询向量预计算（见类注释），让请求直达 store-group 解析
        p.setDisableVectorMatch(true);
        p.setKnowledgeBaseIds(List.of(kbIds));
        return p;
    }

    // ── validateSameEmbeddingModel ──────────────────────────────────────────

    @Test
    void multiKbWithDifferentEmbeddingModelsIsRejected() {
        when(modelFactsPort.findFacts("emb-a")).thenReturn(facts("modelA"));
        when(modelFactsPort.findFacts("emb-b")).thenReturn(facts("modelB"));
        when(knowledgeSource.findSearchFacts("kb-a")).thenReturn(kb("kb-a", null, "emb-a"));
        when(knowledgeSource.findSearchFacts("kb-b")).thenReturn(kb("kb-b", null, "emb-b"));

        assertThatThrownBy(() -> service.hybridSearch("kb-a", params("kb-a", "kb-b")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    // HTTP 400，AppError code 1000
                    assertThat(e.appError().httpCode()).isEqualTo(400);
                    assertThat(e.appError().businessCode())
                            .isEqualTo(RetrievalCode.EMBEDDING_MODEL_MISMATCH.code());
                });
    }

    @Test
    void multiKbSharingOneEmbeddingModelPassesValidation() {
        when(modelFactsPort.findFacts(anyString())).thenReturn(facts("shared"));
        when(knowledgeSource.findSearchFacts("kb-a")).thenReturn(zeroStrategyKb("kb-a", "emb-a"));
        when(knowledgeSource.findSearchFacts("kb-b")).thenReturn(zeroStrategyKb("kb-b", "emb-a"));
        // env-store 组的引擎解析在 RETRIEVE_DRIVER 已配置的机器上也会发生——桩成真实件，
        // 零策略 KB 的 BaseParams 恒空，两种环境下都走 allBaseParamsEmpty → data:null
        when(registry.getRetrieveEngineService(anyString()))
                .thenReturn(new KeywordsVectorHybridRetrieveEngineService(
                        new RecordingRepo(new AtomicReference<>(-1)),
                        EngineTypes.ENGINE_POSTGRES));

        assertThat(service.hybridSearch("kb-a", params("kb-a", "kb-b"))).isNull();
    }

    // ── 归属校验单点 ────────────────────────────────────────────────────────

    @Test
    void foreignTenantKbIsRejectedBeforeEngineResolution() {
        when(knowledgeSource.findSearchFacts("kb-a")).thenReturn(zeroStrategyKb("kb-a", "emb-a"));
        when(knowledgeSource.findSearchFacts("kb-b")).thenReturn(
                new KnowledgeBaseSearchFacts("kb-b", TENANT + 1, "document", "emb-a", null,
                        true, true));

        assertThatThrownBy(() -> service.hybridSearch("kb-a", params("kb-a", "kb-b")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(403);
                    assertThat(e.appError().businessCode()).isEqualTo(FrameworkCode.FORBIDDEN.code());
                });
        verifyNoInteractions(registry);
    }

    @Test
    void partiallyResolvedMultiKbIsRejected() {
        when(knowledgeSource.findSearchFacts("kb-a")).thenReturn(zeroStrategyKb("kb-a", "emb-a"));
        when(knowledgeSource.findSearchFacts("kb-b")).thenReturn(null);

        assertThatThrownBy(() -> service.hybridSearch("kb-a", params("kb-a", "kb-b")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().httpCode()).isEqualTo(404);
                    assertThat(e.appError().businessCode()).isEqualTo(FrameworkCode.NOT_FOUND.code());
                });
        verifyNoInteractions(registry);
    }

    // ── 工厂哨兵 → store 绑定不可用/不可达 ────────────────────────────────────────────────

    @Test
    void crossTenantStoreMapsToStoreBindingUnavailable() {
        when(knowledgeSource.findSearchFacts("kb-1")).thenReturn(kb("kb-1", "store-1", "emb-a"));
        when(ownership.storeOwnedBy("store-1", TENANT)).thenReturn(false);

        assertThatThrownBy(() -> service.hybridSearch("kb-1", params("kb-1")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().code()).isEqualTo(RetrievalCode.STORE_BINDING_UNAVAILABLE.code());
                    assertThat(e.appError().businessCode())
                            .isEqualTo(RetrievalCode.STORE_BINDING_UNAVAILABLE.code());
                });
    }

    @Test
    void unregisteredStoreMapsToStoreUnavailable() {
        when(knowledgeSource.findSearchFacts("kb-1")).thenReturn(kb("kb-1", "ghost-store", "emb-a"));
        when(ownership.storeOwnedBy("ghost-store", TENANT)).thenReturn(true);
        when(registry.getOrLoadByStoreId(TENANT, "ghost-store"))
                .thenThrow(RetrieveEngineException.VECTOR_STORE_NOT_FOUND);

        assertThatThrownBy(() -> service.hybridSearch("kb-1", params("kb-1")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().code()).isEqualTo(RetrievalCode.STORE_UNAVAILABLE.code());
                    assertThat(e.appError().businessCode())
                            .isEqualTo(RetrievalCode.STORE_UNAVAILABLE.code());
                });
    }

    @Test
    void unownedStoreWithoutRegistrationWiringMapsToBindingUnavailableBeforeRegistry() {
        // 归属为假时不查注册表（resolveBoundEngine 的短路序）
        when(knowledgeSource.findSearchFacts("kb-1")).thenReturn(kb("kb-1", "store-x", "emb-a"));
        when(ownership.storeOwnedBy("store-x", TENANT)).thenReturn(false);

        assertThatThrownBy(() -> service.hybridSearch("kb-1", params("kb-1")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).appError().code())
                .isEqualTo(RetrievalCode.STORE_BINDING_UNAVAILABLE.code());
    }

    // ── 扇出纯逻辑 ──────────────────────────────────────────────────────────

    @Test
    void mixedEngineTypesDetection() {
        assertThat(HybridStoreGroupRouter.hasMixedEngineTypes(List.of())).isFalse();
        assertThat(HybridStoreGroupRouter.hasMixedEngineTypes(List.of(
                new RetrieveResult(List.of(), "postgres", "vector")))).isFalse();
        assertThat(HybridStoreGroupRouter.hasMixedEngineTypes(List.of(
                new RetrieveResult(List.of(), "postgres", "vector"),
                new RetrieveResult(List.of(), "postgres", "keywords")))).isFalse();
        assertThat(HybridStoreGroupRouter.hasMixedEngineTypes(List.of(
                new RetrieveResult(List.of(), "postgres", "vector"),
                new RetrieveResult(List.of(), "elasticsearch", "vector")))).isTrue();
    }

    @Test
    void knownEngineTypesMatchGoTable() {
        assertThat(HybridStoreGroupRouter.isKnownEngineType("postgres")).isTrue();
        assertThat(HybridStoreGroupRouter.isKnownEngineType("elasticsearch")).isTrue();
        assertThat(HybridStoreGroupRouter.isKnownEngineType("elastic_faiss")).isTrue();
        assertThat(HybridStoreGroupRouter.isKnownEngineType("infinity")).isTrue();
        assertThat(HybridStoreGroupRouter.isKnownEngineType("tencent_vectordb")).isTrue();
        assertThat(HybridStoreGroupRouter.isKnownEngineType("sqlite")).isTrue();
        assertThat(HybridStoreGroupRouter.isKnownEngineType("mystery")).isFalse();
    }

    @Test
    void storeKindLabelNeverEchoesUuid() {
        assertThat(HybridStoreGroupRouter.storeKindLabel("")).isEqualTo("env");
        assertThat(HybridStoreGroupRouter.storeKindLabel("some-uuid")).isEqualTo("bound");
    }

    @Test
    void multiStoreTimeoutDefaultsTo30s() {
        assertThat(HybridStoreGroupRouter.multiStoreRetrieveTimeout()).isEqualTo(30);
    }

    @Test
    void singleGroupFastPathPassesTopKWithoutTouchingBaseParams() {
        AtomicReference<Integer> seenTopK = new AtomicReference<>(-1);
        RetrieveParams base = new RetrieveParams();
        base.query = "q";
        base.topK = 11;
        base.retrieverType = EngineTypes.RETRIEVER_VECTOR;

        KeywordsVectorHybridRetrieveEngineService engine =
                new KeywordsVectorHybridRetrieveEngineService(new RecordingRepo(seenTopK),
                        EngineTypes.ENGINE_POSTGRES);
        HybridSearchService.StoreGroup group = new HybridSearchService.StoreGroup(
                "", TENANT, List.of("kb-1"), compositeOf(engine),
                List.of(base), 42);

        HybridStoreGroupRouter router =
                new HybridStoreGroupRouter(null, null, null, null, null);
        List<RetrieveResult> out = router.retrieveFromStores(List.of(group));

        assertThat(out).hasSize(1).as("RecordingRepo 返回一条命中");
        assertThat(out.get(0).results().get(0).chunkId).isEqualTo("c-42").as("TopK 进了检索参数");
        assertThat(seenTopK.get()).isEqualTo(42).as("Retrieve 收到覆写后的 TopK");
        assertThat(base.topK).isEqualTo(11).as("BaseParams 保持不可变");
    }

    @Test
    void multiGroupFanoutIsAllOrNothing() {
        // 两组：一组成功、一组失败 → 整条检索失败（all-or-nothing，任一失败即整条失败）
        RecordingRepo ok = new RecordingRepo(new AtomicReference<>(-1));
        RecordingRepo bad = new RecordingRepo(new AtomicReference<>(-1));
        bad.failureOnRetrieve = new IllegalStateException("store down");

        HybridSearchService.StoreGroup g1 = new HybridSearchService.StoreGroup("s1", TENANT,
                List.of("kb-1"), compositeOf(engineOf(ok)),
                List.of(vectorParams(5)), 5);
        HybridSearchService.StoreGroup g2 = new HybridSearchService.StoreGroup("s2", TENANT,
                List.of("kb-2"), compositeOf(engineOf(bad)),
                List.of(vectorParams(5)), 5);

        HybridStoreGroupRouter router =
                new HybridStoreGroupRouter(null, null, null, null, null);
        assertThatThrownBy(() -> router.retrieveFromStores(List.of(g1, g2)))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.appError().code())
                            .isEqualTo(RetrievalCode.STORE_RETRIEVAL_FAILED.code());
                    assertThat(e.appError().businessCode())
                            .isEqualTo(RetrievalCode.STORE_RETRIEVAL_FAILED.code());
                });
    }

    /** 按引擎类型直查的小注册表（绕开 ofSingle 的包内可见性）。 */
    private static CompositeRetrieveEngine compositeOf(
            RetrieveEngineService engine) {
        return CompositeRetrieveEngine.create(new RetrieveEngineRegistry() {
            @Override
            public void register(RetrieveEngineService service) {
            }

            @Override
            public RetrieveEngineService getRetrieveEngineService(
                    String engineType) {
                return engine;
            }

            @Override
            public List<RetrieveEngineService>
                    getAllRetrieveEngineServices() {
                return List.of(engine);
            }

            @Override
            public void registerWithStoreId(String storeId,
                                            RetrieveEngineService
                                                    service) {
            }

            @Override
            public RetrieveEngineService getByStoreId(
                    String storeId) {
                return engine;
            }

            @Override
            public RetrieveEngineService getOrLoadByStoreId(
                    long tenantId, String storeId) {
                return engine;
            }

            @Override
            public void unregisterByStoreId(String storeId) {
            }

            @Override
            public boolean canRebuildStores() {
                return false;
            }
        }, List.of(new RetrieverEngineParams(EngineTypes.RETRIEVER_VECTOR,
                EngineTypes.ENGINE_POSTGRES)));
    }

    private KeywordsVectorHybridRetrieveEngineService engineOf(RecordingRepo repo) {
        return new KeywordsVectorHybridRetrieveEngineService(repo, EngineTypes.ENGINE_POSTGRES);
    }

    private static RetrieveParams vectorParams(int topK) {
        RetrieveParams p = new RetrieveParams();
        p.query = "q";
        p.topK = topK;
        p.retrieverType = EngineTypes.RETRIEVER_VECTOR;
        return p;
    }

    /** 记录 topK / 可注入失败的假仓库。 */
    static final class RecordingRepo
            implements RetrieveEngineRepository {
        final AtomicReference<Integer> seenTopK;
        RuntimeException failureOnRetrieve;

        RecordingRepo(AtomicReference<Integer> seenTopK) {
            this.seenTopK = seenTopK;
        }

        @Override
        public String engineType() {
            return EngineTypes.ENGINE_POSTGRES;
        }

        @Override
        public List<String> support() {
            return List.of(EngineTypes.RETRIEVER_VECTOR);
        }

        @Override
        public void save(EngineTypes.IndexInfo indexInfo, Map<String, Object> params) {
        }

        @Override
        public void batchSave(List<EngineTypes.IndexInfo> indexInfoList,
                              Map<String, Object> params) {
        }

        @Override
        public long estimateStorageSize(List<EngineTypes.IndexInfo> indexInfoList,
                                        Map<String, Object> params) {
            return 0;
        }

        @Override
        public void deleteByChunkIdList(List<String> chunkIdList, int dimension,
                                        String knowledgeType) {
        }

        @Override
        public void deleteBySourceIdList(List<String> sourceIdList, int dimension,
                                         String knowledgeType) {
        }

        @Override
        public void deleteByKnowledgeIdList(List<String> knowledgeIdList, int dimension,
                                            String knowledgeType) {
        }

        @Override
        public void copyIndices(String sourceKnowledgeBaseId,
                                Map<String, String> sourceToTargetKbIdMap,
                                Map<String, String> sourceToTargetChunkIdMap,
                                String targetKnowledgeBaseId, int dimension,
                                String knowledgeType) {
        }

        @Override
        public void batchUpdateChunkEnabledStatus(Map<String, Boolean> chunkStatusMap) {
        }

        @Override
        public void batchUpdateChunkTagId(Map<String, String> chunkTagMap) {
        }

        @Override
        public List<RetrieveResult> retrieve(RetrieveParams params) {
            seenTopK.set(params.topK);
            if (failureOnRetrieve != null) {
                throw failureOnRetrieve;
            }
            IndexWithScore hit = new IndexWithScore();
            hit.chunkId = "c-" + params.topK;
            return List.of(new RetrieveResult(List.of(hit),
                    EngineTypes.ENGINE_POSTGRES, params.retrieverType));
        }
    }
}
