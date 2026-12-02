package com.ragagent.session.qa.knowledge;

import com.ragagent.session.rag.ChatManage;
import com.ragagent.session.rag.EventManager;
import com.ragagent.session.rag.PipelineEventType;
import com.ragagent.session.rag.PipelineLog;
import com.ragagent.session.rag.PipelineProgress;
import com.ragagent.session.rag.PipelineProgress.StageProgress;
import com.ragagent.session.rag.plugin.PluginError;
import com.ragagent.session.runtime.SessionTrace;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * KnowledgeQA <b>Pipeline 事件执行</b>：事件顺序、PluginError 分派、降级、进度窗口与
 * 阶段观测——自 {@code SessionKnowledgeQaService#knowledgeQAByEvent} 外提。
 *
 * <p>职责边界：Runner 不拥有 HTTP 请求/响应与请求级上下文——取消判据以
 * {@code cancelProbe} 参数显式传入（ThreadLocal 的设置/移除留在门面入口，
 * 本类不读不改 ThreadLocal）；{@code SessionLookupScope} 的标记/清理由原有属主负责，
 * Runner 不新增一份清理逻辑。执行顺序（引用事件先于回答流、SEARCH_NOTHING 提前返回、
 * 取消先于检索无结果判定）与外提前逐字一致。</p>
 */
@Component
final class QaPipelineRunner {

    private static final Logger log = LoggerFactory.getLogger(QaPipelineRunner.class);

    private final EventManager eventManager;
    private final SessionQaFallback fallback;

    QaPipelineRunner(EventManager eventManager, SessionQaFallback fallback) {
        this.eventManager = eventManager;
        this.fallback = fallback;
    }

    /** 执行事件序列；cancelProbe = 请求级取消探针（null = 无探针，线程 interrupt 仍生效）。 */
    void run(ChatManage chatManage, List<PipelineEventType> eventList,
            Supplier<String> cancelProbe) {
        log.info("Start processing knowledge base question answering through events");
        log.info("Knowledge base question answering parameters, session ID: {}, query: {}",
                chatManage.getSessionId(), chatManage.getQuery());

        List<PipelineEventType> methods = new ArrayList<>(eventList);
        log.info("Trigger event list: {}", methods.stream().map(PipelineEventType::key).toList());

        long pipelineStart = System.currentTimeMillis();
        PipelineEventType lastRetrievalStage =
                PipelineProgress.lastConsolidatedRetrievalStage(eventList, chatManage);
        ProgressWindows windows = new ProgressWindows(chatManage);
        for (PipelineEventType eventType : eventList) {
            long stageStart = System.currentTimeMillis();
            SessionTrace.SpanHandle stageSpan = openStageSpan(eventType, chatManage);
            windows.beginIfWindowStart(eventType, stageStart);
            // Emit references before answer streaming（complete 关流前必达）
            if (eventType == PipelineEventType.CHAT_COMPLETION_STREAM) {
                SessionQaFallback.emitKnowledgeReferencesEvent(chatManage);
            }
            PluginError err = eventManager.trigger(eventType, chatManage);
            // 进度窗口先收尾、后取耗时：耗时统计不含进度收尾发射
            windows.endIfWindowClosed(eventType, lastRetrievalStage, err);
            long stageDuration = System.currentTimeMillis() - stageStart;

            // 阶段 span 收尾（输出时长；SEARCH_NOTHING 不算错误）
            if (stageSpan != null) {
                String stageErr = err != null && err != PluginError.SEARCH_NOTHING
                        ? (err.cause() != null ? err.cause().getMessage() : err.description) : null;
                stageSpan.finish(Map.of("durationMs", stageDuration), null, stageErr);
            }

            // 用户停止：先于"检索无结果"判定
            if (cancelled(cancelProbe)) {
                PipelineLog.warn("Pipeline", "stage_cancelled", Map.of(
                        "event", eventType.key(), "duration_ms", stageDuration, "reason", "context canceled"));
                throw new RuntimeException("context canceled");
            }

            if (err == PluginError.SEARCH_NOTHING) {
                PipelineLog.warn("Pipeline", "stage_fallback", Map.of(
                        "event", eventType, "duration_ms", stageDuration,
                        "reason", "search_nothing", "strategy", chatManage.getFallbackStrategy()));
                fallback.handleFallbackResponse(chatManage);
                return;
            }

            if (err != null) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("event", eventType);
                f.put("durationMs", stageDuration);
                f.put("error_type", err.errorType);
                f.put("description", err.description);
                PipelineLog.error("Pipeline", "stage_failed", f);
                throw err.cause() != null ? new RuntimeException(err.cause()) : new RuntimeException(err.description);
            }

            PipelineLog.info("Pipeline", "stage_complete", Map.of(
                    "event", eventType, "duration_ms", stageDuration));
        }

        Map<String, Object> f = new LinkedHashMap<>();
        f.put("sessionId", chatManage.getSessionId());
        f.put("total_stages", eventList.size());
        f.put("totalDurationMs", System.currentTimeMillis() - pipelineStart);
        PipelineLog.info("Pipeline", "all_stages_complete", f);
    }

    /**
     * 阶段 span 包住本阶段；CHAT_COMPLETION_STREAM 跳过——
     * 该阶段的 chat.completion.stream generation 已覆盖完整时长，再套一层
     * 会产出"视觉上超出父节点"的子观测。
     */
    private static SessionTrace.SpanHandle openStageSpan(PipelineEventType eventType,
            ChatManage chatManage) {
        if (eventType == PipelineEventType.CHAT_COMPLETION_STREAM) {
            return null;
        }
        return SessionTrace.start(
                "pipeline." + eventType.key(), null,
                Map.of("event_type", eventType.key(),
                        "session_id", chatManage.getSessionId() == null
                                ? "" : chatManage.getSessionId()));
    }

    /** 取消判据：线程 interrupt 优先，其次请求级探针。 */
    private static boolean cancelled(Supplier<String> cancelProbe) {
        if (Thread.currentThread().isInterrupted()) {
            return true;
        }
        return cancelProbe != null && cancelProbe.get() != null;
    }

    /** QueryUnderstand 与共用检索进度窗口的进行态（各窗口至多一个，开/收判定不重排）。 */
    private static final class ProgressWindows {
        private final ChatManage chatManage;
        private StageProgress retrievalProgress;
        private long retrievalStart;
        private StageProgress understandProgress;
        private long understandStart;

        ProgressWindows(ChatManage chatManage) {
            this.chatManage = chatManage;
        }

        void beginIfWindowStart(PipelineEventType eventType, long stageStart) {
            if (eventType == PipelineEventType.QUERY_UNDERSTAND
                    && PipelineProgress.shouldEmitQueryUnderstandProgress(chatManage)) {
                understandStart = stageStart;
                understandProgress = PipelineProgress.beginQueryUnderstandProgress(chatManage);
            }
            if (PipelineProgress.isConsolidatedRetrievalStage(eventType, chatManage)
                    && retrievalProgress == null) {
                retrievalStart = stageStart;
                retrievalProgress = PipelineProgress.beginRetrievalProgress(chatManage);
            }
        }

        void endIfWindowClosed(PipelineEventType eventType, PipelineEventType lastRetrievalStage,
                PluginError err) {
            if (understandProgress != null && eventType == PipelineEventType.QUERY_UNDERSTAND) {
                PipelineProgress.endQueryUnderstandProgress(chatManage, understandProgress,
                        understandStart, err);
                understandProgress = null;
            }
            if (retrievalProgress != null
                    && PipelineProgress.shouldCloseRetrievalProgress(eventType, lastRetrievalStage,
                            err)) {
                PipelineProgress.endRetrievalProgress(chatManage, retrievalProgress,
                        retrievalStart, err);
                retrievalProgress = null;
            }
        }
    }
}
