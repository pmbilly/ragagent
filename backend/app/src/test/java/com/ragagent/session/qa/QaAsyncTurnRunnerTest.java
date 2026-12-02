package com.ragagent.session.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.agentengine.api.ErrorData;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.session.conversation.SessionLookupScope;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.qa.QaRequestAssembler.QaMode;
import com.ragagent.session.qa.QaRequestAssembler.QaRequest;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;
import com.ragagent.session.qa.QaRequestAssembler.SseStreamContext;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 异步执行段的既有行为：租户传播、NORMAL 兜底、AGENT 终态/steer 交接、错误事件与完成信号。
 */
class QaAsyncTurnRunnerTest {

    private final QaEngineDispatcher dispatcher = mock(QaEngineDispatcher.class);
    private final QaAttachmentResolver attachments = mock(QaAttachmentResolver.class);
    private final QaSseOrchestrator sse = mock(QaSseOrchestrator.class);
    private final QaTurnFinalizer finalizer = mock(QaTurnFinalizer.class);
    private final SteerRunCoordinator steer = mock(SteerRunCoordinator.class);
    private final StreamManager streamManager = mock(StreamManager.class);
    private final EventBusInterface eventBus = mock(EventBusInterface.class);
    private final QaAsyncTurnRunner.NormalTerminalFinalizer normalFinalizer =
            mock(QaAsyncTurnRunner.NormalTerminalFinalizer.class);
    private final SteerRunCoordinator.FollowUpLauncher launcher = mock(SteerRunCoordinator.FollowUpLauncher.class);

    @org.junit.jupiter.api.BeforeEach
    void bindTenant() {
        TenantContext.set(10000L, null, "member", false, "u-1", false);
    }

    @org.junit.jupiter.api.AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @SuppressWarnings("unchecked")
    private QaAsyncTurnRunner runner(TenantConfigLookup tenantService) {
        ObjectProvider<TenantConfigLookup> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(tenantService);
        when(sse.resolveErrorLocale()).thenReturn(Locale.ENGLISH);
        when(sse.wireText(any(), any())).thenReturn("wire");
        doAnswer(inv -> {
            Runnable body = inv.getArgument(1);
            body.run();
            return null;
        }).when(finalizer).runWithTenant(any(), any());
        return new QaAsyncTurnRunner(dispatcher, attachments, sse, finalizer, steer, streamManager, provider);
    }

    private QaRequestContext reqCtx() {
        QaRequestContext ctx = new QaRequestContext();
        ctx.sessionId = "5001";
        ctx.query = "问题";
        ctx.userMessageId = "101";
        Session session = new Session();
        session.setTenantId(10002L);
        ctx.session = session;
        Message assistant = new Message();
        assistant.setId(201L);
        ctx.assistantMessage = assistant;
        return ctx;
    }

    private SseStreamContext streamCtx() {
        SseStreamContext ctx = new SseStreamContext();
        ctx.eventBus = eventBus;
        ctx.assistantMessage = new Message();
        ctx.assistantMessage.setId(201L);
        return ctx;
    }

    @Test
    @DisplayName("NORMAL 成功：完成信号放行，不触发兜底")
    void normalSuccessCompletesAsyncDone() throws Exception {
        QaAsyncTurnRunner runner = runner(null);
        when(dispatcher.dispatch(any(QaRequest.class), eq(QaMode.NORMAL), any())).thenReturn(false);
        CompletableFuture<Void> done = new CompletableFuture<>();

        runner.start(reqCtx(), QaMode.NORMAL, streamCtx(), done, normalFinalizer, launcher);

        done.get(5, TimeUnit.SECONDS);
        verify(normalFinalizer, never()).finalize(any(), any());
        verify(finalizer, never()).completeAssistantMessage(any(), any(), any(), any());
    }

    @Test
    @DisplayName("NORMAL 早段失败：错误事件按原 stage/wireText 发出并走兜底")
    void normalFailureEmitsErrorAndFinalizes() throws Exception {
        QaAsyncTurnRunner runner = runner(null);
        when(dispatcher.dispatch(any(QaRequest.class), eq(QaMode.NORMAL), any()))
                .thenThrow(new IllegalStateException("boom"));
        CompletableFuture<Void> done = new CompletableFuture<>();
        QaRequestContext ctx = reqCtx();

        runner.start(ctx, QaMode.NORMAL, streamCtx(), done, normalFinalizer, launcher);

        done.get(5, TimeUnit.SECONDS);
        ArgumentCaptor<Event> evt = ArgumentCaptor.forClass(Event.class);
        verify(eventBus).emit(evt.capture());
        assertThat(evt.getValue().getType()).isEqualTo(EventType.EVENT_ERROR);
        ErrorData data = (ErrorData) evt.getValue().getData();
        assertThat(data.getError()).isEqualTo("wire");
        assertThat(data.getStage()).isEqualTo("knowledge_qa_execution");
        verify(normalFinalizer).finalize(eq(ctx), any());
    }

    @Test
    @DisplayName("NORMAL 取消：取消终态赢家 + 兜底收尾")
    void normalCancelFinalizesCancelled() throws Exception {
        QaAsyncTurnRunner runner = runner(null);
        when(dispatcher.dispatch(any(QaRequest.class), eq(QaMode.NORMAL), any())).thenReturn(false);
        SseStreamContext stream = streamCtx();
        stream.cancelled = true;
        CompletableFuture<Void> done = new CompletableFuture<>();

        runner.start(reqCtx(), QaMode.NORMAL, stream, done, normalFinalizer, launcher);

        done.get(5, TimeUnit.SECONDS);
        assertThat(stream.cancelled).isTrue();
        verify(normalFinalizer).finalize(any(), any());
    }

    @Test
    @DisplayName("AGENT 失败终态：完成半成品、清 live-run、按原顺序踢两次 steer")
    void agentFailureFinalizesAndKicksSteer() throws Exception {
        QaAsyncTurnRunner runner = runner(null);
        when(dispatcher.dispatch(any(QaRequest.class), eq(QaMode.AGENT), any())).thenReturn(true);
        when(steer.kickNextRunFromSteerBacklog(any(), any(), any())).thenReturn(false);
        SseStreamContext stream = streamCtx();
        CompletableFuture<Void> done = new CompletableFuture<>();
        QaRequestContext ctx = reqCtx();
        stream.assistantMessage = ctx.assistantMessage;

        runner.start(ctx, QaMode.AGENT, stream, done, normalFinalizer, launcher);

        done.get(5, TimeUnit.SECONDS);
        assertThat(stream.lifecycle.state()).isEqualTo(TurnLifecycle.State.FAILED);
        verify(finalizer).completeAssistantMessage(
                eq(ctx.assistantMessage), eq("问题"), eq("101"), eq(10002L));
        verify(streamManager).clearLiveRun("5001", "201");
        verify(steer, times(2)).kickNextRunFromSteerBacklog(eq(ctx), eq(stream), eq(launcher));
        verify(normalFinalizer, never()).finalize(any(), any());
    }

    @Test
    @DisplayName("共享 agent：异步段切到 effectiveTenantId，SessionLookupScope 在收尾后清理")
    void propagatesEffectiveTenant() throws Exception {
        TenantConfigLookup tenantService = mock(TenantConfigLookup.class);
        when(tenantService.storageView(10002L))
                .thenReturn(new TenantConfigLookup.TenantStorageView(10002L, null, null));
        QaAsyncTurnRunner runner = runner(tenantService);
        AtomicReference<Long> seenTenant = new AtomicReference<>();
        when(dispatcher.dispatch(any(QaRequest.class), eq(QaMode.NORMAL), any())).thenAnswer(inv -> {
            seenTenant.set(TenantContext.currentTenantId());
            return false;
        });
        QaRequestContext ctx = reqCtx();
        ctx.effectiveTenantId = 10002L;
        CompletableFuture<Void> done = new CompletableFuture<>();

        runner.start(ctx, QaMode.NORMAL, streamCtx(), done, normalFinalizer, launcher);

        done.get(5, TimeUnit.SECONDS);
        assertThat(seenTenant.get()).isEqualTo(10002L);
        assertThat(SessionLookupScope.isMarked()).isFalse();
    }
}
