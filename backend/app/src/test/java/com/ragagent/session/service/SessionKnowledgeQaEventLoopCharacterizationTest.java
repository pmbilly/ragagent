package com.ragagent.session.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventHandler;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tracing.langfuse.LangfuseAttributes;
import com.ragagent.framework.tracing.langfuse.QaLangfuseRecorder;
import com.ragagent.framework.tracing.langfuse.RecordedSpan;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.modelruntime.api.ModelFactoryPort;
import com.ragagent.modelruntime.api.ModelParameters;
import com.ragagent.modelruntime.api.ModelRowView;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.conversation.SessionLookupScope;
import com.ragagent.session.domain.conversation.Session;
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
 * WP4 表征：{@code knowledgeQAByEvent} 的事件执行、降级、取消与观测（矩阵 B/C）。
 *
 * <p>直接以手装 ChatManage 调公开入口：事件按输入列表顺序触发且不重排不去重、
 * 引用事件先于回答流、SEARCH_NOTHING 走 fallback 提前返回、PluginError 的
 * cause/描述传播、取消探针与线程 interrupt 的文案与清理（探针经 {@code knowledgeQA}
 * 真实入口注入）、进度窗口单开单收、阶段 span 跳过规则（经录制型 LangfuseManager
 * 观测）。只调公开入口——WP6 事件循环搬迁后本类不改断言。</p>
 */
class SessionKnowledgeQaEventLoopCharacterizationTest {

    private EventManager eventManager;
    private RecorderPlugin recorder;
    private RecordingBus bus;
    private SessionKnowledgeQaService service;
    private final QaLangfuseRecorder langfuse = new QaLangfuseRecorder();

    @BeforeEach
    void setUp() {
        eventManager = new EventManager();
        recorder = new RecorderPlugin();
        eventManager.register(recorder);
        bus = new RecordingBus(new ArrayList<>());
        ModelRowView chatModel = new ModelRowView("chat-model", "Chat", "KnowledgeQA",
                "remote", "active", false, new ModelParameters());
        ModelCatalogReader modelCatalog = mock(ModelCatalogReader.class);
        org.mockito.Mockito.when(modelCatalog.listModels()).thenReturn(List.of(chatModel));
        org.mockito.Mockito.when(modelCatalog.findModel("chat-model")).thenReturn(chatModel);
        service = new SessionKnowledgeQaService(eventManager, new ConversationProperties(),
                modelCatalog, mock(KnowledgeEntryReadPort.class),
                mock(KnowledgeBaseReadPort.class),
                mock(ModelFactoryPort.class), mock(TenantConfigLookup.class),
                mock(WebSearchProviderPort.class), mock(AgentResolver.class));
        service.setModelContextFactory(com.ragagent.session.ModelContextTestSupport.factory());
        langfuse.install();
    }

    @AfterEach
    void tearDown() {
        langfuse.uninstall();
        SessionLookupScope.clear();
        // 兜底清残留 interrupt 标记（线程 interrupt 用例自查清理，双保险）
        Thread.interrupted();
    }

    // ── 替身 ──────────────────────────────────────────────

    static final class RecorderPlugin implements Plugin {
        final List<PipelineEventType> triggered = new ArrayList<>();
        final Map<PipelineEventType, PluginError> errors = new HashMap<>();
        ChatManage lastState;
        /** 与事件总线共享的跨触发者顺序表（null = 不参与）。 */
        List<Object> sharedOrder;

        @Override
        public PluginError onEvent(PipelineEventType eventType, PipelineState state, Chain next) {
            triggered.add(eventType);
            lastState = (ChatManage) state;
            if (sharedOrder != null) {
                sharedOrder.add(eventType);
            }
            return errors.get(eventType);
        }

        @Override
        public PipelineEventType[] activationEvents() {
            return PipelineEventType.values();
        }
    }

    static final class RecordingBus implements EventBusInterface {
        final List<Object> sharedOrder;

        RecordingBus(List<Object> sharedOrder) {
            this.sharedOrder = sharedOrder;
        }

        @Override public void on(String eventType, EventHandler handler) { }

        @Override public void emit(Event event) {
            if (sharedOrder != null) {
                sharedOrder.add(event);
            }
        }
    }

    private static ChatManage chatManage(String fallbackStrategy) {
        ChatManage cm = new ChatManage();
        cm.setSessionId("s-1");
        cm.setQuery("问题");
        cm.getRuntime().setEventBus(null);
        cm.setFallbackStrategy(fallbackStrategy);
        cm.setFallbackResponse("兜底文案");
        return cm;
    }

    /** 以共享顺序表执行事件（总线与插件写同一张表，触发与发射可对序）。 */
    private List<Object> runEvents(ChatManage cm, PipelineEventType... events) {
        List<Object> order = new ArrayList<>();
        recorder.sharedOrder = order;
        cm.getRuntime().setEventBus(new RecordingBus(order));
        service.knowledgeQAByEvent(cm, List.of(events));
        return order;
    }

    // ── 矩阵 B：事件执行 ──────────────────────────────────

    @Test
    @DisplayName("事件按输入列表顺序触发，不重排不去重")
    void eventsRunInInputOrderWithoutReorderingOrDedup() {
        ChatManage cm = chatManage("fixed");

        runEvents(cm,
                PipelineEventType.LOAD_HISTORY, PipelineEventType.LOAD_HISTORY,
                PipelineEventType.MEMORY_RECALL);

        assertThat(recorder.triggered).containsExactly(
                PipelineEventType.LOAD_HISTORY, PipelineEventType.LOAD_HISTORY,
                PipelineEventType.MEMORY_RECALL);
    }

    @Test
    @DisplayName("引用事件仍在 CHAT_COMPLETION_STREAM 阶段触发前发出")
    void referencesEventEmittedBeforeChatCompletionStream() {
        ChatManage cm = chatManage("fixed");
        cm.getMerged().setResults(List.of(new SearchResult()));

        List<Object> order = runEvents(cm,
                PipelineEventType.MEMORY_RECALL, PipelineEventType.CHAT_COMPLETION_STREAM);

        int referencesAt = indexOfType(order, EventType.EVENT_AGENT_REFERENCES);
        int streamAt = indexOfEvent(order, PipelineEventType.CHAT_COMPLETION_STREAM);
        assertThat(referencesAt).as("引用事件已发出").isGreaterThanOrEqualTo(0);
        assertThat(streamAt).as("回答流阶段已触发").isGreaterThanOrEqualTo(0);
        assertThat(referencesAt).as("引用事件先于回答流触发").isLessThan(streamAt);
    }

    @Test
    @DisplayName("SEARCH_NOTHING 走现有 fallback 并返回，不被当成普通错误；后续事件不再触发")
    void searchNothingFallsBackAndReturns() {
        ChatManage cm = chatManage("fixed");
        recorder.errors.put(PipelineEventType.CHUNK_SEARCH_PARALLEL, PluginError.SEARCH_NOTHING);

        runEvents(cm,
                PipelineEventType.CHUNK_SEARCH_PARALLEL, PipelineEventType.FILTER_TOP_K,
                PipelineEventType.INTO_CHAT_MESSAGE);

        assertThat(recorder.triggered)
                .as("SEARCH_NOTHING 后终止，后续阶段不触发")
                .containsExactly(PipelineEventType.CHUNK_SEARCH_PARALLEL);
        assertThat(cm.getAnswer().getChatResponse()).isNotNull();
        assertThat(cm.getAnswer().getChatResponse().getContent()).isEqualTo("兜底文案");
    }

    @Test
    @DisplayName("fixed 降级发出 EVENT_AGENT_FINAL_ANSWER 终态事件")
    void fixedFallbackEmitsFinalAnswerEvent() {
        ChatManage cm = chatManage("fixed");
        recorder.errors.put(PipelineEventType.MEMORY_RECALL, PluginError.SEARCH_NOTHING);

        List<Object> order = runEvents(cm, PipelineEventType.MEMORY_RECALL);

        assertThat(indexOfType(order, EventType.EVENT_AGENT_FINAL_ANSWER))
                .as("fallback 答案事件已发出").isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("model 策略但 fallbackPrompt 为空：回落 fixed 文案（现有降级形态）")
    void modelFallbackWithEmptyPromptFallsBackToFixed() {
        ChatManage cm = chatManage("model");
        recorder.errors.put(PipelineEventType.MEMORY_RECALL, PluginError.SEARCH_NOTHING);

        runEvents(cm, PipelineEventType.MEMORY_RECALL);

        assertThat(cm.getAnswer().getChatResponse().getContent()).isEqualTo("兜底文案");
    }

    @Test
    @DisplayName("其他 PluginError 带 cause：抛 RuntimeException 且 cause 保留；后续事件不再触发")
    void pluginErrorWithCausePropagatesCause() {
        ChatManage cm = chatManage("fixed");
        Throwable cause = new IllegalStateException("boom");
        recorder.errors.put(PipelineEventType.MEMORY_RECALL,
                new PluginError(cause, "记忆召回失败", "memory_failed"));

        assertThatThrownBy(() -> runEvents(cm,
                PipelineEventType.LOAD_HISTORY, PipelineEventType.MEMORY_RECALL,
                PipelineEventType.CHAT_COMPLETION_STREAM))
                .isInstanceOf(RuntimeException.class)
                .hasCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("boom");
        assertThat(recorder.triggered)
                .containsExactly(PipelineEventType.LOAD_HISTORY, PipelineEventType.MEMORY_RECALL);
    }

    @Test
    @DisplayName("其他 PluginError 无 cause：异常消息为描述文本")
    void pluginErrorWithoutCauseUsesDescription() {
        ChatManage cm = chatManage("fixed");
        recorder.errors.put(PipelineEventType.MEMORY_RECALL,
                new PluginError(null, "rerank failed", "rerank_failed"));

        assertThatThrownBy(() -> runEvents(cm, PipelineEventType.MEMORY_RECALL))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("rerank failed")
                .hasNoCause();
    }

    @Test
    @DisplayName("取消探针置位：跑完已触发阶段后抛 context canceled，CANCEL_PROBE 随 finally 清理")
    void knowledgeQaCancelProbeThrowsAndCleansUp() {
        QaRequestAssembler.QaRequest req = new QaRequestAssembler.QaRequest();
        Session session = new Session();
        session.setId("s-1");
        session.setTenantId(10001L);
        req.session = session;
        req.query = "问题";
        req.cancellationProbe = () -> "context canceled";

        assertThatThrownBy(() -> service.knowledgeQA(req, bus))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("context canceled");
        assertThat(recorder.triggered)
                .as("探针在首阶段完成后立即判取消")
                .containsExactly(PipelineEventType.LOAD_HISTORY);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();

        // 再次执行（探针 null）：全程无取消——CANCEL_PROBE 已被 finally 清理
        req.cancellationProbe = null;
        service.knowledgeQA(req, bus);
        assertThat(recorder.triggered).endsWith(PipelineEventType.CHAT_COMPLETION_STREAM);
    }

    @Test
    @DisplayName("取消探针置位且首事件 SEARCH_NOTHING：取消优先于降级收尾（真实入口）")
    void cancelProbeTakesPrecedenceOverSearchNothingFallback() {
        ConversationProperties localCfg = new ConversationProperties();
        localCfg.setMaxRounds(0); // 纯聊天管线 = [MEMORY_RECALL, CHAT_COMPLETION_STREAM]
        EventManager localEvents = new EventManager();
        RecorderPlugin localRecorder = new RecorderPlugin();
        localRecorder.errors.put(PipelineEventType.MEMORY_RECALL, PluginError.SEARCH_NOTHING);
        localEvents.register(localRecorder);
        ModelRowView chatModel = new ModelRowView("chat-model", "Chat", "KnowledgeQA",
                "remote", "active", false, new ModelParameters());
        ModelCatalogReader modelCatalog = mock(ModelCatalogReader.class);
        when(modelCatalog.listModels()).thenReturn(List.of(chatModel));
        when(modelCatalog.findModel("chat-model")).thenReturn(chatModel);
        SessionKnowledgeQaService svc = new SessionKnowledgeQaService(localEvents, localCfg,
                modelCatalog, mock(KnowledgeEntryReadPort.class),
                mock(KnowledgeBaseReadPort.class), mock(ModelFactoryPort.class),
                mock(TenantConfigLookup.class), mock(WebSearchProviderPort.class),
                mock(AgentResolver.class));
        svc.setModelContextFactory(com.ragagent.session.ModelContextTestSupport.factory());
        QaRequestAssembler.QaRequest req = new QaRequestAssembler.QaRequest();
        Session session = new Session();
        session.setId("s-1");
        session.setTenantId(10001L);
        req.session = session;
        req.query = "问题";
        req.cancellationProbe = () -> "context canceled";
        List<Object> order = new ArrayList<>();

        assertThatThrownBy(() -> svc.knowledgeQA(req, new RecordingBus(order)))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("context canceled");
        assertThat(localRecorder.triggered).as("只执行首阶段，后续事件不触发")
                .containsExactly(PipelineEventType.MEMORY_RECALL);
        assertThat(localRecorder.lastState.getAnswer().getChatResponse())
                .as("取消路径不走降级：无 fallback ChatResponse").isNull();
        assertThat(order.stream().noneMatch(o -> o instanceof Event event
                && EventType.EVENT_AGENT_FINAL_ANSWER.equals(event.getType())))
                .as("无 fallback 终态事件").isTrue();
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    @Test
    @DisplayName("线程 interrupt 与探针同判据：错误文案 context canceled；finally 后标志清理")
    void threadInterruptProducesSameCancelError() {
        QaRequestAssembler.QaRequest req = new QaRequestAssembler.QaRequest();
        Session session = new Session();
        session.setId("s-1");
        session.setTenantId(10001L);
        req.session = session;
        req.query = "问题";
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> service.knowledgeQA(req, bus))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessage("context canceled");
        } finally {
            Thread.interrupted();
        }
        assertThat(recorder.triggered).containsExactly(PipelineEventType.LOAD_HISTORY);
    }

    @Test
    @DisplayName("SessionLookupScope 标记清理由原有属主负责：事件循环不新增清理逻辑")
    void eventLoopDoesNotTouchSessionLookupScope() {
        ChatManage cm = chatManage("fixed");
        SessionLookupScope.mark();
        try {
            runEvents(cm, PipelineEventType.MEMORY_RECALL);
            assertThat(SessionLookupScope.isMarked())
                    .as("事件循环不得清掉入口打的标记").isTrue();
        } finally {
            SessionLookupScope.clear();
        }
    }

    // ── 矩阵 C：观测 ──────────────────────────────────────

    @Test
    @DisplayName("qa.setup span 创建且收尾输出 stages/knowledge_base_ids/search_targets；"
            + "阶段 span 跳过 CHAT_COMPLETION_STREAM")
    void setupSpanAndStageSpanRules() {
        QaRequestAssembler.QaRequest req = new QaRequestAssembler.QaRequest();
        Session session = new Session();
        session.setId("s-1");
        session.setTenantId(10001L);
        req.session = session;
        req.query = "问题";

        service.knowledgeQA(req, bus);

        List<String> spanNames = langfuse.spans().stream().map(s -> s.name).toList();
        assertThat(spanNames).contains("qa.setup");
        assertThat(spanNames).containsSubsequence("pipeline.load_history", "pipeline.memory_recall");
        assertThat(spanNames)
                .as("CHAT_COMPLETION_STREAM 不额外套阶段 span")
                .doesNotContain("pipeline.chat_completion_stream");
        RecordedSpan setup = langfuse.spans().stream()
                .filter(s -> "qa.setup".equals(s.name)).findFirst().orElseThrow();
        assertThat(setup.attributes.get(LangfuseAttributes.ATTR_OBS_METADATA))
                .contains("s-1");
        assertThat(setup.attributes.get(LangfuseAttributes.ATTR_OBS_OUTPUT))
                .as("setup 收尾输出含 stages/KB 列表/检索目标数")
                .contains("stages").contains("knowledge_base_ids").contains("search_targets");
        assertThat(setup.statusMessage).as("正常路径无错误状态").isNull();

        RecordedSpan stage = langfuse.spans().stream()
                .filter(s -> "pipeline.load_history".equals(s.name)).findFirst().orElseThrow();
        assertThat(stage.attributes.get(LangfuseAttributes.ATTR_OBS_METADATA))
                .contains("load_history").contains("s-1");
    }

    @Test
    @DisplayName("阶段 span 错误收尾：底层 cause 消息进错误状态；SEARCH_NOTHING 不算错误")
    void stageSpanErrorAndSearchNothingSemantics() {
        ChatManage cm = chatManage("fixed");
        recorder.errors.put(PipelineEventType.LOAD_HISTORY,
                new PluginError(new IllegalStateException("db down"), "加载历史失败", "history_failed"));
        cm.getRuntime().setEventBus(new RecordingBus(new ArrayList<>()));

        assertThatThrownBy(() -> service.knowledgeQAByEvent(cm,
                List.of(PipelineEventType.LOAD_HISTORY, PipelineEventType.MEMORY_RECALL)))
                .isInstanceOf(RuntimeException.class);
        RecordedSpan failed = langfuse.spans().stream()
                .filter(s -> "pipeline.load_history".equals(s.name)).findFirst().orElseThrow();
        assertThat(failed.statusMessage).as("错误描述=底层 cause 消息").isEqualTo("db down");

        langfuse.clear();
        ChatManage cm2 = chatManage("fixed");
        recorder.errors.put(PipelineEventType.MEMORY_RECALL, PluginError.SEARCH_NOTHING);
        runEvents(cm2, PipelineEventType.MEMORY_RECALL);
        RecordedSpan nothing = langfuse.spans().stream()
                .filter(s -> "pipeline.memory_recall".equals(s.name)).findFirst().orElseThrow();
        assertThat(nothing.statusMessage).as("SEARCH_NOTHING 不算错误").isNull();
    }

    @Test
    @DisplayName("QueryUnderstand 与检索进度窗口：单开单收，开始先于窗口首阶段触发")
    void progressWindowsBeginAndEndOnce() {
        ChatManage cm = chatManage("fixed");
        cm.setEnableRewrite(true);

        List<Object> order = runEvents(cm,
                PipelineEventType.QUERY_UNDERSTAND,
                PipelineEventType.CHUNK_SEARCH_PARALLEL,
                PipelineEventType.CHUNK_RERANK,
                PipelineEventType.CHUNK_MERGE,
                PipelineEventType.FILTER_TOP_K);

        long progressStarts = order.stream()
                .filter(o -> o instanceof Event e
                        && EventType.EVENT_AGENT_TOOL_CALL.equals(e.getType())).count();
        long progressEnds = order.stream()
                .filter(o -> o instanceof Event e
                        && EventType.EVENT_AGENT_TOOL_RESULT.equals(e.getType())).count();
        assertThat(progressStarts).as("query_understand + retrieval 各一次 tool_call").isEqualTo(2);
        assertThat(progressEnds).as("两个窗口各收一次 tool_result").isEqualTo(2);
        int firstToolCall = order.stream()
                .filter(o -> o instanceof Event e
                        && EventType.EVENT_AGENT_TOOL_CALL.equals(e.getType()))
                .mapToInt(order::indexOf).findFirst().orElse(-1);
        int quTrigger = indexOfEvent(order, PipelineEventType.QUERY_UNDERSTAND);
        assertThat(firstToolCall).isGreaterThanOrEqualTo(0);
        assertThat(firstToolCall).as("进度开始先于 QUERY_UNDERSTAND 触发").isLessThan(quTrigger);
    }

    // ── 顺序表辅助 ────────────────────────────────────────

    private static int indexOfType(List<Object> order, String eventType) {
        for (int i = 0; i < order.size(); i++) {
            if (order.get(i) instanceof Event event && eventType.equals(event.getType())) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOfEvent(List<Object> order, PipelineEventType type) {
        return order.indexOf(type);
    }
}
