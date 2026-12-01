package com.ragagent.session.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventHandler;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.modelruntime.api.ModelFactoryPort;
import com.ragagent.modelruntime.api.ModelParameters;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.rag.ChatManage;
import com.ragagent.session.rag.EventManager;
import com.ragagent.session.rag.PipelineEventType;
import com.ragagent.session.rag.PipelineState;
import com.ragagent.session.rag.plugin.Plugin;
import com.ragagent.session.rag.plugin.PluginError;
import com.ragagent.websearch.api.WebSearchProviderPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * WP4 表征：无 LLM 的 {@code searchKnowledge} 搜索装配与四阶段事件循环（矩阵 D）。
 *
 * <p>缺租户上下文的异常、空目标空列表、RetrievalConfig 缺省/无效值回退、
 * Rerank 模型选择、ChatManage 关键字段（tenant/query/user/KB/知识/阈值）、
 * 固定事件顺序 CHUNK_SEARCH → CHUNK_RERANK → CHUNK_MERGE → FILTER_TOP_K、
 * SEARCH_NOTHING 空列表与其他错误的 QA_PIPELINE_FAILED/500。只调公开入口——
 * WP6 搜索协作者搬迁后本类不改断言。</p>
 */
class SessionKnowledgeQaSearchKnowledgeCharacterizationTest {

    private static final long TENANT = 10001L;

    private ConversationProperties cfg;
    private ModelCatalogReader modelCatalog;
    private KnowledgeEntryReadPort entryRead;
    private KnowledgeBaseReadPort knowledgeCatalog;
    private TenantConfigLookup tenantService;
    private EventManager eventManager;
    private RecorderPlugin recorder;
    private SearchBus bus;
    private SessionKnowledgeQaService service;
    private final com.ragagent.framework.tracing.langfuse.QaLangfuseRecorder langfuse =
            new com.ragagent.framework.tracing.langfuse.QaLangfuseRecorder();

    @BeforeEach
    void setUp() {
        cfg = new ConversationProperties();
        modelCatalog = mock(ModelCatalogReader.class);
        knowledgeCatalog = mock(KnowledgeBaseReadPort.class);
        entryRead = mock(KnowledgeEntryReadPort.class);
        tenantService = mock(TenantConfigLookup.class);
        eventManager = new EventManager();
        recorder = new RecorderPlugin();
        eventManager.register(recorder);
        bus = new SearchBus();
        service = new SessionKnowledgeQaService(eventManager, cfg, modelCatalog, entryRead, knowledgeCatalog,
                mock(ModelFactoryPort.class), tenantService,
                mock(WebSearchProviderPort.class), mock(AgentResolver.class));
        service.setModelContextFactory(com.ragagent.session.ModelContextTestSupport.factory());
        KnowledgeBaseRowView kb = new KnowledgeBaseRowView();
        kb.setId("kb-1");
        kb.setTenantId(TENANT);
        kb.setType("text");
        when(knowledgeCatalog.getAllTenantById("kb-1")).thenReturn(kb);
        when(entryRead.getKnowledgeBatchWithSharedAccess(TENANT, List.of("k-1")))
                .thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    // ── 替身 ──────────────────────────────────────────────

    static final class RecorderPlugin implements Plugin {
        final List<PipelineEventType> triggered = new ArrayList<>();
        final Map<PipelineEventType, PluginError> errors = new HashMap<>();
        ChatManage lastState;
        Runnable onEventAction;
        /** 首事件内 freeze 探针：请求段 setter 已 freeze 应抛此异常。 */
        IllegalStateException freezeViolation;
        /** 意外可变时的标记（探针已回写原值，防次生失败掩盖首因）。 */
        String freezeProbeMutationFallback;

        @Override
        public PluginError onEvent(PipelineEventType eventType, PipelineState state, Chain next) {
            triggered.add(eventType);
            lastState = (ChatManage) state;
            if (triggered.size() == 1) {
                probeFreeze((ChatManage) state);
            }
            if (onEventAction != null) {
                onEventAction.run();
            }
            return errors.get(eventType);
        }

        private void probeFreeze(ChatManage cm) {
            String original = cm.getQuery();
            try {
                cm.setQuery("freeze-probe");
                freezeProbeMutationFallback = "freeze-probe";
                cm.setQuery(original);
            } catch (IllegalStateException e) {
                freezeViolation = e;
            }
        }

        @Override
        public PipelineEventType[] activationEvents() {
            return PipelineEventType.values();
        }
    }

    static final class SearchBus implements EventBusInterface {
        final List<Event> events = new ArrayList<>();

        @Override public void on(String eventType, EventHandler handler) { }
        @Override public void emit(Event event) {
            events.add(event);
        }
    }

    private void setTenant() {
        TenantContext.set(TENANT, null, null, false, null, false);
    }

    private List<SearchResult> search(List<String> kbIds, List<String> knowledgeIds, String query) {
        return service.searchKnowledge(kbIds, knowledgeIds, List.of(), query);
    }

    // ── 矩阵 D ──────────────────────────────────────────────

    @Test
    @DisplayName("缺少租户上下文：现有异常保持（workspace ID not found in context）")
    void missingTenantContextThrows() {
        assertThatThrownBy(() -> search(List.of("kb-1"), List.of(), "问题"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("workspace ID not found in context");
    }

    @Test
    @DisplayName("无检索目标返回空列表（不触发任何事件）")
    void emptyTargetsReturnEmptyList() {
        setTenant();

        List<SearchResult> results = search(List.of(), List.of(), "问题");

        assertThat(results).isEmpty();
        assertThat(recorder.triggered).isEmpty();
    }

    @Test
    @DisplayName("事件顺序固定：CHUNK_SEARCH → CHUNK_RERANK → CHUNK_MERGE → FILTER_TOP_K")
    void searchEventsRunInFixedOrder() {
        setTenant();

        List<SearchResult> results = search(List.of("kb-1"), List.of(), "问题");

        assertThat(recorder.triggered).containsExactly(
                PipelineEventType.CHUNK_SEARCH, PipelineEventType.CHUNK_RERANK,
                PipelineEventType.CHUNK_MERGE, PipelineEventType.FILTER_TOP_K);
        assertThat(results).as("无插件写结果 → merged null → 空列表").isEmpty();
    }

    @Test
    @DisplayName("ChatManage 字段：tenant/query/user/KB/知识目标/检索阈值/rewriteQuery 冻结前装配")
    void chatManageFieldsCarryRequestAndRetrievalConfig() {
        setTenant();
        when(tenantService.retrievalConfig(TENANT)).thenReturn(Map.of(
                "embeddingTopK", 5, "vectorThreshold", 0.9, "keywordThreshold", 0.8,
                "rerankTopK", 7, "rerankThreshold", 0.6, "rerankModelId", "rerank-1"));
        ModelParameters rerankParams = new ModelParameters();
        when(modelCatalog.listModels()).thenReturn(List.of(
                new ModelRowView("chat-model", "Chat", "KnowledgeQA", "remote", "active", false, rerankParams),
                new ModelRowView("rerank-9", "R9", "Rerank", "remote", "active", false, rerankParams)));
        List<String> knowledgeIds = List.of("k-1");

        search(List.of("kb-1"), knowledgeIds, "查询词");

        ChatManage cm = recorder.lastState;
        assertThat(cm.getTenantId()).isEqualTo(TENANT);
        assertThat(cm.getQuery()).isEqualTo("查询词");
        assertThat(cm.getUserId()).as("无 principal 主体 → owner 空串").isEmpty();
        assertThat(cm.getKnowledgeBaseIds()).containsExactly("kb-1");
        assertThat(cm.getKnowledgeIds()).containsExactly("k-1");
        assertThat(cm.getSearchTargets()).hasSize(1);
        assertThat(cm.getSearchTargets().get(0).knowledgeBaseId()).isEqualTo("kb-1");
        assertThat(cm.getEmbeddingTopK()).isEqualTo(5);
        assertThat(cm.getVectorThreshold()).isEqualTo(0.9);
        assertThat(cm.getKeywordThreshold()).isEqualTo(0.8);
        assertThat(cm.getRerankTopK()).isEqualTo(7);
        assertThat(cm.getRerankThreshold()).isEqualTo(0.6);
        assertThat(cm.getRerankModelId()).isEqualTo("rerank-1");
        assertThat(cm.getMaxRounds()).isEqualTo(cfg.getMaxRounds());
        assertThat(cm.getQueryPlan().getRewriteQuery()).isEqualTo("查询词");
    }

    @Test
    @DisplayName("RetrievalConfig 非法 TopK/召回阈值回退，负重排阈值作为显式值保留")
    void invalidRetrievalValuesFallBackToDefaults() {
        setTenant();
        when(tenantService.retrievalConfig(TENANT)).thenReturn(Map.of(
                "embeddingTopK", -3, "vectorThreshold", -1.0,
                "keywordThreshold", -2.0, "rerankTopK", 0, "rerankThreshold", -5.0));

        search(List.of("kb-1"), List.of(), "问题");

        ChatManage cm = recorder.lastState;
        assertThat(cm.getEmbeddingTopK()).isEqualTo(30);
        assertThat(cm.getVectorThreshold()).isEqualTo(0.2);
        assertThat(cm.getKeywordThreshold()).isEqualTo(0.3);
        assertThat(cm.getRerankTopK()).isEqualTo(30);
        assertThat(cm.getRerankThreshold()).isEqualTo(-5.0);
    }

    @Test
    @DisplayName("RetrievalConfig 读取失败：保持缺省（GetEffective* 兜底）")
    void retrievalConfigFailureKeepsDefaults() {
        setTenant();
        when(tenantService.retrievalConfig(TENANT)).thenThrow(new IllegalStateException("db"));

        search(List.of("kb-1"), List.of(), "问题");

        ChatManage cm = recorder.lastState;
        assertThat(cm.getEmbeddingTopK()).isEqualTo(30);
        assertThat(cm.getVectorThreshold()).isEqualTo(0.2);
    }

    @Test
    @DisplayName("Rerank 模型选择：配置未设时取第一个 Rerank 类型模型")
    void rerankModelSelectionFallsBackToFirstRerankModel() {
        setTenant();
        when(tenantService.retrievalConfig(TENANT)).thenReturn(Map.of());
        ModelParameters params = new ModelParameters();
        when(modelCatalog.listModels()).thenReturn(List.of(
                new ModelRowView("chat-model", "Chat", "KnowledgeQA", "remote", "active", false, params),
                new ModelRowView("rerank-9", "R9", "Rerank", "remote", "active", false, params)));

        search(List.of("kb-1"), List.of(), "问题");

        assertThat(recorder.lastState.getRerankModelId()).isEqualTo("rerank-9");
    }

    @Test
    @DisplayName("SEARCH_NOTHING：返回空列表，后续阶段不再触发")
    void searchNothingReturnsEmptyList() {
        setTenant();
        recorder.errors.put(PipelineEventType.CHUNK_SEARCH, PluginError.SEARCH_NOTHING);

        List<SearchResult> results = search(List.of("kb-1"), List.of(), "问题");

        assertThat(results).isEmpty();
        assertThat(recorder.triggered).containsExactly(PipelineEventType.CHUNK_SEARCH);
    }

    @Test
    @DisplayName("其他管线错误：QA_PIPELINE_FAILED / 500；后续阶段不再触发")
    void pipelineErrorBecomesQaPipelineFailed500() {
        setTenant();
        recorder.errors.put(PipelineEventType.CHUNK_RERANK,
                new PluginError(new IllegalStateException("rerank down"), "重排失败", "rerank_failed"));

        assertThatThrownBy(() -> search(List.of("kb-1"), List.of(), "问题"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).appError().code())
                        .isEqualTo(SessionCode.QA_PIPELINE_FAILED.code()))
                .satisfies(e -> assertThat(((BizException) e).appError().httpCode())
                        .as("管线错误 HTTP 状态 500").isEqualTo(500));
        assertThat(recorder.triggered).containsExactly(
                PipelineEventType.CHUNK_SEARCH, PipelineEventType.CHUNK_RERANK);
    }

    @Test
    @DisplayName("merged 非空：保持原结果顺序与内容返回；merged null 返回空列表")
    void mergedResultsPreserveOrderAndContent() {
        setTenant();
        SearchResult first = new SearchResult();
        SearchResult second = new SearchResult();
        List<SearchResult> produced = List.of(first, second);
        recorder.onEventAction = () -> {
            if (recorder.triggered.size() == 4) {
                recorder.lastState.getMerged().setResults(new ArrayList<>(produced));
            }
        };

        List<SearchResult> results = search(List.of("kb-1"), List.of(), "问题");

        assertThat(results).containsExactly(first, second);
    }

    @Test
    @DisplayName("首事件触发时搜索请求段已 freeze（首事件内 setter 探针应被拒）")
    void searchRequestSegmentFrozenBeforeFirstEvent() {
        setTenant();

        search(List.of("kb-1"), List.of(), "问题");

        assertThat(recorder.freezeViolation)
                .as("搜索流首个事件内：请求段 setter 应被 freeze 拒绝")
                .isNotNull()
                .hasMessage("request segment is frozen");
        assertThat(recorder.freezeProbeMutationFallback)
                .as("freeze 探针不得意外改写成功").isNull();
        assertThat(recorder.lastState.getQuery()).isEqualTo("问题");
    }

    @Test
    @DisplayName("搜索流阶段 span：恒开（含 SEARCH_NOTHING），metadata 带 flow=search_knowledge")
    void searchStageSpans() {
        langfuse.install();
        try {
            setTenant();
            recorder.errors.put(PipelineEventType.CHUNK_SEARCH, PluginError.SEARCH_NOTHING);

            List<SearchResult> results = search(List.of("kb-1"), List.of(), "问题");

            assertThat(results).isEmpty();
            assertThat(recorder.triggered).containsExactly(PipelineEventType.CHUNK_SEARCH);
            List<String> spanNames = langfuse.spans().stream().map(s -> s.name).toList();
            assertThat(spanNames).contains("pipeline.chunk_search");
            com.ragagent.framework.tracing.langfuse.RecordedSpan span = langfuse.spans().stream()
                    .filter(s -> "pipeline.chunk_search".equals(s.name)).findFirst().orElseThrow();
            assertThat(span.attributes
                    .get(com.ragagent.framework.tracing.langfuse.LangfuseAttributes.ATTR_OBS_METADATA))
                    .as("搜索流 metadata 标 flow=search_knowledge").contains("search_knowledge");
            assertThat(span.statusMessage).as("SEARCH_NOTHING 的 span 不算错误").isNull();
        } finally {
            langfuse.uninstall();
        }
    }
}
