package com.ragagent.session.qa;


import com.ragagent.agentengine.api.AgentCompleteData;
import com.ragagent.agentengine.api.AgentFinalAnswerData;
import com.ragagent.agentengine.api.AgentThoughtData;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.framework.web.SseSink;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.qa.QaRequestAssembler.QaMode;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;
import com.ragagent.session.qa.QaRequestAssembler.SseStreamContext;
import io.micrometer.core.instrument.Metrics;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import org.springframework.stereotype.Component;

/**
 * {@code KnowledgeQaController} 的**执行/落库簇**：一整轮 QA 的编排（模式分派、
 * follow-up 交接与回滚、租户作用域）、轮次消息落库（用户消息构造/回滚）、并发守卫。
 *
 * <p>同步执行段只保留入口、消息写入调用、SSE 建立与启动/等待；虚拟线程、租户传播、
 * 引擎分派与异步收尾在 {@link QaAsyncTurnRunner}。</p>
 */
@Component
public final class QaTurnExecutor {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(QaTurnExecutor.class);

    private final QaTurnMessageWriter messageWriter;
    private final SteerFollowUpRunner steerFollowUpRunner;
    private final StreamManager streamManager;
    private final QaSseOrchestrator sseOrchestrator;
    private final QaTurnFinalizer turnFinalizer;
    private final QaAsyncTurnRunner asyncTurnRunner;

    public QaTurnExecutor(QaTurnMessageWriter messageWriter, StreamManager streamManager,
            QaSseOrchestrator sseOrchestrator, QaTurnFinalizer turnFinalizer,
            QaAsyncTurnRunner asyncTurnRunner) {
        this.messageWriter = messageWriter;
        this.streamManager = streamManager;
        this.sseOrchestrator = sseOrchestrator;
        this.turnFinalizer = turnFinalizer;
        this.asyncTurnRunner = asyncTurnRunner;
        this.steerFollowUpRunner = new SteerFollowUpRunner(turnFinalizer, streamManager);
    }

    public void executeQA(QaRequestContext reqCtx, QaMode mode, boolean generateTitle,
            SseSink sink) throws IOException {
        executeQA(reqCtx, mode, generateTitle, sink, null);
    }
    /**
     * @param asyncDone skipSSE 调用方（steer follow-up）的完成信号：异步 runner 收尾后
     *                  complete；HTTP 调用方传 null。
     */
    private void executeQA(QaRequestContext reqCtx, QaMode mode, boolean generateTitle,
            SseSink sink, CompletableFuture<Void> asyncDone) throws IOException {
        String sessionId = reqCtx.sessionId;
        Metrics.counter("ragagent.qa.turns", "mode", mode.name().toLowerCase(Locale.ROOT)).increment();

        asyncTurnRunner.persistLastRequestStateAsync(reqCtx, mode);
        if (mode == QaMode.AGENT) {
            rejectIfOtherAgentRunLive(reqCtx);
        }
        // agent 模式的 query 帧由 setupSSEStream 内的 writeAgentQueryEvent 直写流；
        // 不向空 EventBus 发事件（该实例无任何订阅者）。

        boolean createdUser = reqCtx.userMessageId.isEmpty();
        boolean createdAssistant =
                reqCtx.assistantMessage == null || reqCtx.assistantMessage.getId() == null;
        messageWriter.persistTurnOrFail(reqCtx);
        carryOverSteerEvents(reqCtx, sessionId);

        SseStreamContext streamCtx = setupSseOrRollback(
                reqCtx, mode, generateTitle, createdUser, createdAssistant);
        if (mode == QaMode.NORMAL) {
            registerQuickAnswerHandlers(streamCtx, reqCtx, sessionId);
        }
        asyncTurnRunner.start(reqCtx, mode, streamCtx, asyncDone,
                this::finalizeNormalOnTerminal, this::runFollowUp);

        if (sink == null) {
            // 无 SSE 客户端（steer follow-up 等）：仍需盯 STOP/终态，否则取消无人接收
            sseOrchestrator.startHeadlessPump(sessionId, reqCtx.assistantMessageId(), streamCtx);
            return;
        }
        boolean shouldWaitForTitle = generateTitle && reqCtx.session.getTitle() != null
                && reqCtx.session.getTitle().isEmpty();
        sseOrchestrator.handleAgentEventsForSSE(sink, sessionId, reqCtx.assistantMessageId(),
                reqCtx.requestId, streamCtx, shouldWaitForTitle, reqCtx.resourceRewriter);
    }

    /** steer carry-over：本 run 公布为 live 之前接上。 */
    private void carryOverSteerEvents(QaRequestContext reqCtx, String sessionId) {
        if (reqCtx.steerCarryOver != null && !reqCtx.steerCarryOver.isEmpty()
                && reqCtx.assistantMessage != null) {
            try {
                streamManager.appendSteerEvents(
                        sessionId, IdCodec.format(reqCtx.assistantMessage.getId()),
                        reqCtx.steerCarryOver);
            } catch (RuntimeException e) {
                log.warn("steer carry-over append failed for session {}", sessionId, e);
            }
        }
    }

    /**
     * 建流并公布 live。
     *
     * <p>失败时先回滚已落库的消息，再抛：409 = 本会话已有另一轮在跑；503 = 公布失败。</p>
     */
    private SseStreamContext setupSseOrRollback(QaRequestContext reqCtx, QaMode mode,
            boolean generateTitle, boolean createdUser, boolean createdAssistant) {
        SseStreamContext streamCtx = sseOrchestrator.setupSSEStream(reqCtx, generateTitle, mode);
        if (streamCtx.liveRunFailed) {
            messageWriter.rollbackTurnMessages(reqCtx, createdUser, createdAssistant);
            if (streamCtx.liveRunExists) {
                throw BizException.of(SessionCode.TURN_ALREADY_RUNNING, 409);
            }
            throw BizException.of(SessionCode.TURN_PUBLISH_FAILED, 503);
        }
        return streamCtx;
    }

    /** 快答路径：timeline 记录器 + reasoning 累积 + 完成事件。 */
    private void registerQuickAnswerHandlers(
            SseStreamContext streamCtx, QaRequestContext reqCtx, String sessionId) {
        sseOrchestrator.registerQuickAnswerTimelineRecorder(streamCtx.eventBus,
                streamCtx.assistantMessage, streamCtx.messageGate);
        streamCtx.eventBus.on(EventType.EVENT_AGENT_THOUGHT, evt -> {
            if (evt.getData() instanceof AgentThoughtData data && !data.getContent().isEmpty()) {
                synchronized (streamCtx.messageGate.monitor()) {
                    QaTurnSteps.appendQuickAnswerReasoning(
                            streamCtx.assistantMessage, data.getContent());
                }
            }
        });

        // 事件在桥接虚拟线程触发，TenantContext 是 ThreadLocal——注册时捕获
        // session 租户，触发时 replay（与 stop 处理器同款纪律 #1）。
        final long normalSessionTenantId = reqCtx.session.getTenantId();
        streamCtx.eventBus.on(EventType.EVENT_AGENT_FINAL_ANSWER, evt -> {
            if (!(evt.getData() instanceof AgentFinalAnswerData data)) {
                return;
            }
            Message am = streamCtx.assistantMessage;
            synchronized (streamCtx.messageGate.monitor()) {
                am.setContent(am.getContent() + QaRequestAssembler.orEmpty(data.getContent()));
                if (data.isFallback()) {
                    am.setFallback(true);
                }
                // NORMAL 主链的 usage 由流式插件聚合后随终态帧带回；落库与账本走收尾方。
                if (data.getUsage() != null) {
                    am.setUsage(data.getUsage());
                }
                if (data.isDone()) {
                    // 终态帧只表示“流关闭”：outcome=FAILED 说明是异常/超时收束，不是业务成功
                    boolean failed = "FAILED".equals(data.getOutcome());
                    TurnLifecycle.State terminal = failed
                            ? TurnLifecycle.State.FAILED : TurnLifecycle.State.DONE;
                    if (!streamCtx.lifecycle.finish(terminal)) {
                        return; // 已由另一条收尾路径赢下终态
                    }
                    QaTerminalMetrics.record(QaMode.NORMAL, terminal);
                    log.info("Knowledge QA service {} for session: {}",
                            failed ? "failed" : "completed", sessionId);
                    turnFinalizer.runWithTenant(normalSessionTenantId, () -> {
                        turnFinalizer.completeAssistantMessage(am, reqCtx.query,
                                reqCtx.userMessageId, normalSessionTenantId);
                        if (!failed) {
                            Event done = new Event();
                            done.setType(EventType.EVENT_AGENT_COMPLETE);
                            done.setSessionId(sessionId);
                            AgentCompleteData cd = new AgentCompleteData();
                            cd.setFinalAnswer(am.getContent());
                            done.setData(cd);
                            streamCtx.eventBus.emit(done);
                        }
                    });
                }
            }
        });
    }

    /**
     * NORMAL 失败收尾：把 assistant 消息提交为完成态。
     *
     * <p>包级可见是为定向测试能直接钉住这条不变量——它不是一个独立用例，只是
     * finally 里的兜底动作。</p>
     */
    void finalizeNormalOnTerminal(QaRequestContext reqCtx, SseStreamContext streamCtx) {
        TurnLifecycle.State terminal = streamCtx.cancelled
                ? TurnLifecycle.State.CANCELLED : TurnLifecycle.State.FAILED;
        if (streamCtx.lifecycle.finish(terminal)) {
            QaTerminalMetrics.record(QaMode.NORMAL, terminal);
        }
        Message am = streamCtx.assistantMessage;
        if (am == null) {
            return;
        }
        Long sessionTenant = reqCtx.session.getTenantId();
        turnFinalizer.runWithTenant(sessionTenant,
                () -> turnFinalizer.completeAssistantMessage(
                        am, reqCtx.query, reqCtx.userMessageId, sessionTenant));
    }

    private void runFollowUp(QaRequestContext followUp) {
        steerFollowUpRunner.run(followUp,
                next -> executeQaInternal(next, QaMode.AGENT, false, null));
    }
    void executeQaInternal(QaRequestContext reqCtx, QaMode mode, boolean generateTitle,
            SseSink sink) throws IOException {
        if (sink == null) {
            // skipSSE 路径：等待异步段完成后返回
            CompletableFuture<Void> asyncDone = new CompletableFuture<>();
            try {
                executeQA(reqCtx, mode, generateTitle, null, asyncDone);
            } catch (RuntimeException | IOException e) {
                // runner 未起就失败：放行等待者，异常交给 runFollowUp 的 recover 路径
                asyncDone.complete(null);
                throw e;
            }
            asyncDone.join();
            return;
        }
        executeQA(reqCtx, mode, generateTitle, sink, null);
    }
    private void rejectIfOtherAgentRunLive(QaRequestContext reqCtx) {
        var live = streamManager.getLiveRun(reqCtx.sessionId);
        String liveId = live == null ? "" : live.assistantMessageId();
        if (liveId.isEmpty()) {
            return;
        }
        String self = reqCtx.assistantMessage == null ? "" : reqCtx.assistantMessageId();
        if (liveId.equals(self)) {
            return;
        }
        throw BizException.of(SessionCode.TURN_ALREADY_RUNNING, 409);
    }
}
