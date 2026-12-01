package com.ragagent.session.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.channel.api.MessageAttachment;
import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventHandler;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.modelruntime.api.ModelFactoryPort;
import com.ragagent.modelruntime.api.ModelParameters;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.MessageAttachmentsPrompt;
import com.ragagent.session.conversation.SessionLookupScope;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.rag.ChatManage;
import com.ragagent.session.rag.EventManager;
import com.ragagent.session.rag.PipelineEventType;
import com.ragagent.session.rag.PipelineState;
import com.ragagent.session.rag.plugin.Plugin;
import com.ragagent.session.rag.plugin.PluginError;
import com.ragagent.session.support.PipelineViews;
import com.ragagent.websearch.api.WebSearchProviderPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * WP4 表征：{@code knowledgeQA} 的执行计划装配与 Pipeline 选择（矩阵 A）。
 *
 * <p>在搬动装配代码之前把现有行为钉成测试证据：纯聊天/RAG 的事件相对顺序、
 * WEB_FETCH/DATA_ANALYSIS 的加入条件、无视觉能力时的提示词拼接顺序、
 * fallback 缺省、agent 解析次数与 SessionLookupScope 标记时机。
 * 只调用公开入口 {@code knowledgeQA}——WP6 拆分后本类不改断言。</p>
 */
class SessionKnowledgeQaPipelineSelectionCharacterizationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ConversationProperties cfg;
    private ModelCatalogReader modelCatalog;
    private KnowledgeBaseReadPort knowledgeCatalog;
    private AgentResolver agentResolver;
    private TenantConfigLookup tenantService;
    private EventManager eventManager;
    private RecorderPlugin recorder;

    @AfterEach
    void cleanThreadLocals() {
        // knowledgeQA 只 mark 不 clear（清理属主是 KnowledgeQaController）——测试自清
        SessionLookupScope.clear();
    }

    // ── 装配替身 ──────────────────────────────────────────────

    /** 记录触发顺序与触发时的 ChatManage；可按事件注入受控错误。 */
    static final class RecorderPlugin implements Plugin {
        final List<PipelineEventType> triggered = new ArrayList<>();
        ChatManage lastState;
        final Map<PipelineEventType, PluginError> errors = new HashMap<>();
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

    static final class NullEventBus implements EventBusInterface {
        @Override public void on(String eventType, EventHandler handler) { }
        @Override public void emit(Event event) { }
    }

    private SessionKnowledgeQaService newService() {
        cfg = new ConversationProperties();
        modelCatalog = mock(ModelCatalogReader.class);
        knowledgeCatalog = mock(KnowledgeBaseReadPort.class);
        agentResolver = mock(AgentResolver.class);
        tenantService = mock(TenantConfigLookup.class);
        ModelParameters params = new ModelParameters();
        params.setSupportsVision(false);
        ModelRowView chatModel =
                new ModelRowView("chat-model", "Chat", "KnowledgeQA", "remote", "active", false, params);
        when(modelCatalog.listModels()).thenReturn(List.of(chatModel));
        when(modelCatalog.findModel("chat-model")).thenReturn(chatModel);

        KnowledgeBaseRowView kb = new KnowledgeBaseRowView();
        kb.setId("kb-1");
        kb.setTenantId(10001L);
        kb.setType("text");
        when(knowledgeCatalog.getAllTenantById("kb-1")).thenReturn(kb);

        eventManager = new EventManager();
        recorder = new RecorderPlugin();
        eventManager.register(recorder);
        SessionKnowledgeQaService service = new SessionKnowledgeQaService(eventManager, cfg, modelCatalog, mock(KnowledgeEntryReadPort.class), knowledgeCatalog,
                mock(ModelFactoryPort.class), tenantService,
                mock(WebSearchProviderPort.class), agentResolver);
        service.setModelContextFactory(com.ragagent.session.ModelContextTestSupport.factory());
        return service;
    }

    private static Session session(long tenantId) {
        Session session = new Session();
        session.setId("s-1");
        session.setTenantId(tenantId);
        return session;
    }

    private static QaRequestAssembler.QaRequest qaRequest(Session session) {
        QaRequestAssembler.QaRequest req = new QaRequestAssembler.QaRequest();
        req.session = session;
        req.query = "你好";
        return req;
    }

    private static ObjectNode config(String json) {
        try {
            return (ObjectNode) MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ── 矩阵 A ──────────────────────────────────────────────

    @Test
    @DisplayName("纯聊天：MEMORY_RECALL → CHAT_COMPLETION_STREAM；有历史则 LOAD_HISTORY 在前；无检索范围")
    void pureChatPipelineAndUserContent() {
        SessionKnowledgeQaService service = newService();
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.triggered).containsExactly(
                PipelineEventType.LOAD_HISTORY, PipelineEventType.MEMORY_RECALL,
                PipelineEventType.CHAT_COMPLETION_STREAM);
        assertThat(recorder.lastState.getAnswer().getUserContent()).isEqualTo("你好");
        assertThat(recorder.lastState.getKnowledgeBaseIds()).isEmpty();
        assertThat(recorder.lastState.getSearchTargets()).isEmpty();
        // agent 解析仍由 agentResolver.resolveInto 执行且次数不变
        verify(agentResolver, times(1)).resolveInto(req);
    }

    @Test
    @DisplayName("无历史（maxRounds=0）：LOAD_HISTORY 不出现")
    void pureChatWithoutHistorySkipsLoadHistory() {
        SessionKnowledgeQaService service = newService();
        cfg.setMaxRounds(0);
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.triggered).containsExactly(
                PipelineEventType.MEMORY_RECALL, PipelineEventType.CHAT_COMPLETION_STREAM);
    }

    @Test
    @DisplayName("RAG：QUERY_UNDERSTAND → CHUNK_SEARCH_PARALLEL → CHUNK_RERANK → CHUNK_MERGE → "
            + "FILTER_TOP_K → INTO_CHAT_MESSAGE → CHAT_COMPLETION_STREAM 固定相对顺序")
    void ragPipelineOrder() {
        SessionKnowledgeQaService service = newService();
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));
        req.knowledgeBaseIds.add("kb-1");

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.triggered).containsExactly(
                PipelineEventType.LOAD_HISTORY,
                PipelineEventType.MEMORY_RECALL,
                PipelineEventType.QUERY_UNDERSTAND,
                PipelineEventType.CHUNK_SEARCH_PARALLEL,
                PipelineEventType.CHUNK_RERANK,
                PipelineEventType.CHUNK_MERGE,
                PipelineEventType.FILTER_TOP_K,
                PipelineEventType.INTO_CHAT_MESSAGE,
                PipelineEventType.CHAT_COMPLETION_STREAM);
        assertThat(recorder.lastState.getSearchTargets()).hasSize(1);
        assertThat(recorder.lastState.getSearchTargets().get(0).knowledgeBaseId()).isEqualTo("kb-1");
        assertThat(recorder.lastState.getSearchTargets().get(0).type()).isEqualTo("knowledge_base");
    }

    @Test
    @DisplayName("普通 QA：应用/租户/Agent 有效检索配置进入冻结的 ChatManage，显式零值不被覆盖")
    void ragPipelineUsesEffectiveAgentAndTenantRetrievalConfig() {
        SessionKnowledgeQaService service = newService();
        when(tenantService.retrievalConfig(10001L)).thenReturn(Map.of(
                "embeddingTopK", 12, "vectorThreshold", 0.7, "keywordThreshold", 0.6,
                "rerankTopK", 9, "rerankThreshold", 0.4, "rerankModelId", "tenant-rerank"));
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));
        req.knowledgeBaseIds.add("kb-1");
        req.agentConfig = config("{\"modelId\":\"chat-model\",\"embeddingTopK\":10,"
                + "\"vectorThreshold\":0,\"keywordThreshold\":0,\"rerankTopK\":3,"
                + "\"rerankThreshold\":0,\"rerankModelId\":\"\","
                + "\"faqPriorityEnabled\":true,\"faqDirectAnswerThreshold\":0.85,"
                + "\"faqScoreBoost\":1.2}");

        service.knowledgeQA(req, new NullEventBus());

        ChatManage cm = recorder.lastState;
        assertThat(cm.getEmbeddingTopK()).isEqualTo(10);
        assertThat(cm.getVectorThreshold()).isZero();
        assertThat(cm.getKeywordThreshold()).isZero();
        assertThat(cm.getRerankTopK()).isEqualTo(3);
        assertThat(cm.getRerankThreshold()).isZero();
        assertThat(cm.getRerankModelId()).isEqualTo("tenant-rerank");
        assertThat(cm.isFaqPriorityEnabled()).isTrue();
        assertThat(cm.getFaqDirectAnswerThreshold()).isEqualTo(0.85);
        assertThat(cm.getFaqScoreBoost()).isEqualTo(1.2);
    }

    @Test
    @DisplayName("WebSearch 开启：WEB_FETCH 插在 CHUNK_RERANK 与 CHUNK_MERGE 之间")
    void webSearchAddsWebFetch() {
        SessionKnowledgeQaService service = newService();
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));
        req.knowledgeBaseIds.add("kb-1");
        req.webSearchEnabled = true;

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.triggered).containsExactly(
                PipelineEventType.LOAD_HISTORY,
                PipelineEventType.MEMORY_RECALL,
                PipelineEventType.QUERY_UNDERSTAND,
                PipelineEventType.CHUNK_SEARCH_PARALLEL,
                PipelineEventType.CHUNK_RERANK,
                PipelineEventType.WEB_FETCH,
                PipelineEventType.CHUNK_MERGE,
                PipelineEventType.FILTER_TOP_K,
                PipelineEventType.INTO_CHAT_MESSAGE,
                PipelineEventType.CHAT_COMPLETION_STREAM);
        assertThat(recorder.lastState.isWebSearchEnabled()).isTrue();
    }

    @Test
    @DisplayName("DataAnalysis：agent 配置 dataAnalysisEnabled 时按现有条件插入 FILTER_TOP_K 之后")
    void dataAnalysisStageInsertion() {
        SessionKnowledgeQaService service = newService();
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));
        req.knowledgeBaseIds.add("kb-1");
        req.agentRow = new AgentLookup.AgentView("agent-1", "Agent", "", "", null, 10001L);
        req.agentConfig = config(
                "{\"modelId\":\"chat-model\",\"dataAnalysisEnabled\":true,\"vlmModelId\":\"vlm-1\"}");

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.triggered).containsExactly(
                PipelineEventType.LOAD_HISTORY,
                PipelineEventType.MEMORY_RECALL,
                PipelineEventType.QUERY_UNDERSTAND,
                PipelineEventType.CHUNK_SEARCH_PARALLEL,
                PipelineEventType.CHUNK_RERANK,
                PipelineEventType.CHUNK_MERGE,
                PipelineEventType.FILTER_TOP_K,
                PipelineEventType.DATA_ANALYSIS,
                PipelineEventType.INTO_CHAT_MESSAGE,
                PipelineEventType.CHAT_COMPLETION_STREAM);
        assertThat(recorder.lastState.isDataAnalysisEnabled()).isTrue();
        assertThat(recorder.lastState.getVlmModelId()).isEqualTo("vlm-1");
    }

    @Test
    @DisplayName("模型有视觉能力：图片描述不进 userContent")
    void visionCapableModelKeepsUserContentPlain() {
        SessionKnowledgeQaService service = newService();
        ModelParameters params = new ModelParameters();
        params.setSupportsVision(true);
        ModelRowView visionModel =
                new ModelRowView("chat-model", "Chat", "KnowledgeQA", "remote", "active", false, params);
        when(modelCatalog.findModel("chat-model")).thenReturn(visionModel);
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));
        req.imageDescription = "图中是一只猫";

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.lastState.getAnswer().getUserContent()).isEqualTo("你好");
        assertThat(recorder.lastState.getQueryPlan().getImageDescription()).isEqualTo("图中是一只猫");
    }

    @Test
    @DisplayName("无视觉能力：userContent = query + 图片描述块 + 引用上下文（原顺序）")
    void nonVisionModelAppendsImageDescriptionThenQuotedContext() {
        SessionKnowledgeQaService service = newService();
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));
        req.imageDescription = "图中是一只猫";
        req.quotedContext = "引用片段";

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.lastState.getAnswer().getUserContent())
                .isEqualTo("你好\n\n[用户上传图片内容]\n图中是一只猫\n\n引用片段");
    }

    @Test
    @DisplayName("无视觉能力 + 附件：附件提示词段拼接在引用上下文之后（原顺序与内容）")
    void nonVisionModelAppendsAttachmentsPromptLast() {
        SessionKnowledgeQaService service = newService();
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));
        req.imageDescription = "图中是一只猫";
        req.quotedContext = "引用片段";
        MessageAttachment attachment = new MessageAttachment();
        attachment.setId("att-1");
        attachment.setFileName("说明.txt");
        attachment.setFileType(".txt");
        attachment.setFileSize(8L);
        attachment.setContent("附件正文");
        req.attachments.add(attachment);

        service.knowledgeQA(req, new NullEventBus());

        String expected = "你好\n\n[用户上传图片内容]\n图中是一只猫\n\n引用片段"
                + MessageAttachmentsPrompt.build(PipelineViews.ofAttachments(req.attachments));
        assertThat(recorder.lastState.getAnswer().getUserContent()).isEqualTo(expected);
    }

    @Test
    @DisplayName("fallback 策略缺省：配置为空时缺省 fixed")
    void fallbackStrategyDefaultsToFixedWhenUnset() {
        SessionKnowledgeQaService service = newService();
        cfg.setFallbackStrategy("");
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.lastState.getFallbackStrategy()).isEqualTo("fixed");
    }

    @Test
    @DisplayName("首事件触发时请求段已 freeze（首事件内 setter 探针应被拒）")
    void requestSegmentFrozenBeforeFirstPipelineEvent() {
        SessionKnowledgeQaService service = newService();
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));

        service.knowledgeQA(req, new NullEventBus());

        assertThat(recorder.freezeViolation)
                .as("首个 Pipeline 事件内：请求段 setter 应被 freeze 拒绝")
                .isNotNull()
                .hasMessage("request segment is frozen");
        assertThat(recorder.freezeProbeMutationFallback)
                .as("freeze 探针不得意外改写成功").isNull();
        assertThat(recorder.lastState.getQuery()).isEqualTo("你好");
    }

    @Test
    @DisplayName("知识QA 入口打 SessionLookupScope 标记（清理由控制器属主负责）")
    void knowledgeQaMarksSessionLookupScope() {
        SessionKnowledgeQaService service = newService();
        QaRequestAssembler.QaRequest req = qaRequest(session(10001L));

        assertThat(SessionLookupScope.isMarked()).isFalse();
        service.knowledgeQA(req, new NullEventBus());
        assertThat(SessionLookupScope.isMarked()).as("入口 mark 后保持（控制器收尾 clear）").isTrue();
    }
}
