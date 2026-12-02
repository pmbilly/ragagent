package com.ragagent.session.qa;

import com.ragagent.agentengine.api.ErrorData;
import com.ragagent.channel.api.SessionLastRequestState;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.session.conversation.SessionLookupScope;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.qa.QaRequestAssembler.QaMode;
import com.ragagent.session.qa.QaRequestAssembler.QaRequest;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;
import com.ragagent.session.qa.QaRequestAssembler.SseStreamContext;
import io.micrometer.core.instrument.Metrics;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * QA 轮次的异步执行段：虚拟线程启动、租户捕获/重放、引擎分派、错误事件与异步收尾。
 *
 * <p>同步入口（消息写入、SSE 建立、启动/等待）留在 {@link QaTurnExecutor}；
 * 终态写库在 {@link QaTurnFinalizer}，SSE 在 {@link QaSseOrchestrator}。
 * NORMAL 早段兜底与 follow-up 启动通过窄回调传入，不持有执行器。</p>
 */
@Component
public final class QaAsyncTurnRunner {

    private static final Logger log = LoggerFactory.getLogger(QaAsyncTurnRunner.class);

    private final QaEngineDispatcher engineDispatcher;
    private final QaAttachmentResolver attachmentResolver;
    private final QaSseOrchestrator sseOrchestrator;
    private final QaTurnFinalizer turnFinalizer;
    private final SteerRunCoordinator steerCoordinator;
    private final StreamManager streamManager;
    private final TenantConfigLookup tenantService;

    public QaAsyncTurnRunner(QaEngineDispatcher engineDispatcher,
            QaAttachmentResolver attachmentResolver,
            QaSseOrchestrator sseOrchestrator,
            QaTurnFinalizer turnFinalizer,
            SteerRunCoordinator steerCoordinator,
            StreamManager streamManager,
            ObjectProvider<TenantConfigLookup> tenantServiceProvider) {
        this.engineDispatcher = engineDispatcher;
        this.attachmentResolver = attachmentResolver;
        this.sseOrchestrator = sseOrchestrator;
        this.turnFinalizer = turnFinalizer;
        this.steerCoordinator = steerCoordinator;
        this.streamManager = streamManager;
        // 租户服务可选（缺 bean 时降级，与原有手工装配语义一致）
        this.tenantService = tenantServiceProvider.getIfAvailable();
    }

    /** NORMAL 早段失败/取消的兜底（由执行器提供，内部委托终态收尾）。 */
    @FunctionalInterface
    interface NormalTerminalFinalizer {
        void finalize(QaRequestContext reqCtx, SseStreamContext streamCtx);
    }

    /**
     * 输入条状态（纯 UI memo）异步写。
     *
     * <p>派生线程没有 ThreadLocal：不显式捕获-重放，租户会读到 0、owner 为空，
     * {@code updateSessionLastRequestState} 按 (tenant, owner) 过滤后静默 0 行。</p>
     */
    void persistLastRequestStateAsync(QaRequestContext reqCtx, QaMode mode) {
        final TenantContextSnapshot memoTenant = TenantContextSnapshot.capture();
        final String sessionId = reqCtx.sessionId;
        final SessionLastRequestState snapshot = turnFinalizer.lastRequestStateSnapshot(reqCtx, mode);
        Thread.ofVirtual().start(() -> TenantScope.run(memoTenant, () -> {
            SessionLookupScope.mark();
            try {
                turnFinalizer.persistLastRequestState(sessionId, snapshot);
            } finally {
                SessionLookupScope.clear();
            }
        }));
    }

    /**
     * 异步执行段：租户快照 → 引擎调用 → 错误事件 → 收尾。
     *
     * <p>纪律 #1：TenantContext 是 ThreadLocal，跨虚拟线程必须显式 capture/replay。
     * 共享 agent 以源租户为执行租户（模型/KB/MCP 解析范围；身份不变）。</p>
     */
    void start(QaRequestContext reqCtx, QaMode mode, SseStreamContext streamCtx,
            CompletableFuture<Void> asyncDone, NormalTerminalFinalizer normalFailure,
            SteerRunCoordinator.FollowUpLauncher followUpLauncher) {
        final String sessionId = reqCtx.sessionId;
        // 共享 agent → 异步段以源租户为
        // 执行租户（模型/KB/MCP 解析范围；身份不变）；租户不存在则不切换。
        final TenantContextSnapshot requestTenant = requestTenant(reqCtx);
        if (reqCtx.effectiveTenantId == requestTenant.tenantId() && reqCtx.effectiveTenantId != 0) {
            log.info("Using effective tenant {} for shared agent (model/KB/MCP)",
                    reqCtx.effectiveTenantId);
        }
        // 请求线程上捕获错误文案语言（启动虚拟线程之前）；异步线程显式闭包捕获，无 ThreadLocal 传递
        final Locale errorLocale = sseOrchestrator.resolveErrorLocale();
        Thread.Builder.OfVirtual runner = Thread.ofVirtual();
        runner.start(() -> TenantScope.run(requestTenant, () -> runAsync(
                reqCtx, mode, streamCtx, errorLocale,
                asyncDone, normalFailure, followUpLauncher)));
    }

    private TenantContextSnapshot requestTenant(QaRequestContext reqCtx) {
        return reqCtx.effectiveTenantId != 0
                        && tenantService.storageView(reqCtx.effectiveTenantId) != null
                ? TenantContextSnapshot.capture()
                        .withTenantId(reqCtx.effectiveTenantId)
                : TenantContextSnapshot.capture();
    }

    private void runAsync(QaRequestContext reqCtx, QaMode mode, SseStreamContext streamCtx,
            Locale errorLocale, CompletableFuture<Void> asyncDone,
            NormalTerminalFinalizer normalFailure, SteerRunCoordinator.FollowUpLauncher followUpLauncher) {
        String sessionId = reqCtx.sessionId;
        streamCtx.runner = Thread.currentThread();
        boolean failed = false;
        try {
            // 本线程上的会话/消息查询按会话属主
            // 租户范围——共享 agent 场景下当前主体不是属主，带 user 范围会查不到。
            SessionLookupScope.mark();
            failed = executeEngine(reqCtx, mode, streamCtx);
        } catch (RuntimeException serviceErr) {
            failed = true;
            emitErrorEvent(serviceErr, mode, streamCtx, sessionId, errorLocale);
        } finally {
            // 停止按钮会 interrupt 执行线程；收尾要写库，先清中断位
            //（Hikari/JDBC 拒绝在已中断线程上取连接，会导致消息永久未完成）。
            Thread.interrupted();
            if (mode == QaMode.AGENT) {
                finalizeAgent(reqCtx, streamCtx, sessionId, failed, followUpLauncher);
            } else if (failed || streamCtx.cancelled) {
                // NORMAL 早段失败：事件管线不会发出 done，完成位必须在此兜底——
                // 否则该行消息永久 completed=false（AGENT 侧一直有 finally 收尾，
                // 这条不对称正是缺陷来源）。completeAssistantMessage 是 CAS 幂等，
                // 与成功路径的事件收尾并发时只有一方赢。
                normalFailure.finalize(reqCtx, streamCtx);
            }
            // 收尾（含身份相关的库写）完成后再清会话范围标记；租户上下文由 TenantScope 恢复
            SessionLookupScope.clear();
            if (asyncDone != null) {
                asyncDone.complete(null);
            }
        }
    }

    private boolean executeEngine(QaRequestContext reqCtx, QaMode mode, SseStreamContext streamCtx) {
        attachmentResolver.resolveTemporaryAttachments(streamCtx, reqCtx);
        QaRequest qaReq = reqCtx.buildQaRequest();
        // 用户停止 → 引擎取消（取消探针贯穿 think/act/审批等待三条路）：
        // 探针读 streamCtx.cancelled（stop 处理器置位），语义 null=未取消。
        qaReq.cancellationProbe = () -> streamCtx.cancelled ? "context canceled" : null;
        return engineDispatcher.dispatch(qaReq, mode, streamCtx.eventBus);
    }

    private void emitErrorEvent(RuntimeException serviceErr, QaMode mode,
            SseStreamContext streamCtx, String sessionId, Locale errorLocale) {
        Metrics.counter("ragagent.qa.failures", "mode", mode.name().toLowerCase(Locale.ROOT))
                .increment();
        log.error("QA service failed for session {}", sessionId, serviceErr);
        Event errEvt = new Event();
        errEvt.setType(EventType.EVENT_ERROR);
        errEvt.setSessionId(sessionId);
        ErrorData errData = new ErrorData();
        // 错误文案取 wireText：**带** "error code: N, error message: M" 前缀，
        // 前缀本身是契约（见 docs/known-issues/09-e2e-observations.md 的记录），
        // 不要剥成裸 message；只需保证不吐 Java 异常类名。
        errData.setError(sseOrchestrator.wireText(serviceErr, errorLocale));
        errData.setStage(mode == QaMode.NORMAL ? "knowledge_qa_execution" : "agent_execution");
        errData.setSessionId(sessionId);
        errEvt.setData(errData);
        try {
            streamCtx.eventBus.emit(errEvt);
        } catch (RuntimeException ignore) {
            // 流已终止
        }
    }

    private void finalizeAgent(QaRequestContext reqCtx, SseStreamContext streamCtx,
            String sessionId, boolean failed, SteerRunCoordinator.FollowUpLauncher followUpLauncher) {
        TurnLifecycle.State terminal = streamCtx.cancelled
                ? TurnLifecycle.State.CANCELLED
                : (failed ? TurnLifecycle.State.FAILED : TurnLifecycle.State.DONE);
        if (streamCtx.lifecycle.finish(terminal)) {
            QaTerminalMetrics.record(QaMode.AGENT, terminal);
        }
        Message am = streamCtx.assistantMessage;
        // agent 收尾：steer 交接 + 完成 + 清除 live 标记
        //
        // 顺序纪律：收尾必须在**本线程上下文仍完整**时进行；TenantScope 的恢复
        // 在它之后。早先实现先 clear 再 runWithTenant，prev 已空、只剩 tenantId——
        // completeAssistantMessage 的异步索引/follow-up 快照因此丢了
        // principal/userId，owner 推导成 ""，embed（owner=embed_session:…）
        // 与平台（owner=<userId>）会话双双 SessionNotFound。
        Long sessionTenant = reqCtx.session.getTenantId();
        turnFinalizer.runWithTenant(sessionTenant, () -> {
            if (streamCtx.cancelled) {
                Set<String> injected = streamCtx.steerSink != null
                        ? streamCtx.steerSink.injectedIds() : Set.of();
                steerCoordinator.discardSteerBacklog(sessionId,
                        IdCodec.format(am.getId()), injected);
                turnFinalizer.completeAssistantMessage(am, reqCtx.query, reqCtx.userMessageId, sessionTenant);
            } else {
                boolean kicked = steerCoordinator.kickNextRunFromSteerBacklog(
                        reqCtx, streamCtx, followUpLauncher);
                turnFinalizer.completeAssistantMessage(am, reqCtx.query, reqCtx.userMessageId, sessionTenant);
                if (!kicked) {
                    steerCoordinator.kickNextRunFromSteerBacklog(reqCtx, streamCtx, followUpLauncher);
                }
            }
            try {
                streamManager.clearLiveRun(sessionId, IdCodec.format(am.getId()));
            } catch (RuntimeException e) {
                log.warn("live run cleanup failed for session {}", sessionId, e);
            }
            log.info("Agent QA service completed for session: {}", sessionId);
        });
    }
}
