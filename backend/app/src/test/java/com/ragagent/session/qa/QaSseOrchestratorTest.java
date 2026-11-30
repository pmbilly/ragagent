package com.ragagent.session.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.framework.event.EventBusFactory;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.stream.ResponseType;
import com.ragagent.framework.stream.StreamBatch;
import com.ragagent.framework.stream.StreamEvent;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.framework.web.SseSink;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.service.QaRequestAssembler.SseStreamContext;
import com.ragagent.session.service.sse.JsonSseFrameSink;
import com.ragagent.session.service.sse.StreamEventEmitter;
import com.ragagent.storage.support.StreamRewriter;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * SSE 推送主循环的终态契约。
 *
 * <p>核心不变量：{@code error}+done 是终态元素，写出后必须退出轮询；
 * 否则 HTTP 线程会在 {@code while(true)} 里 100ms 一次地空转，直到客户端断开。</p>
 */
class QaSseOrchestratorTest {

    private static final String SESSION_ID = "sess-1";
    private static final String MESSAGE_ID = "msg-1";
    private static final String REQUEST_ID = "req-1";

    private StreamManager streamManager;
    private QaSseOrchestrator orchestrator;
    private final List<String> frames = new ArrayList<>();

    @BeforeEach
    void setUp() {
        streamManager = mock(StreamManager.class);
        JsonSseFrameSink frameWriter = new JsonSseFrameSink(JsonMappers.lenient());
        orchestrator = new QaSseOrchestrator(
                streamManager,
                new StreamEventEmitter(frameWriter),
                mock(SessionService.class),
                mock(MessageService.class),
                frameWriter,
                mock(QaTurnFinalizer.class),
                mock(EventBusFactory.class));
        orchestrator.setErrorRenderer(com.ragagent.fixtures.ErrorHandlerTestFixtures.renderer());
        orchestrator.setErrorLocaleResolver(new com.ragagent.framework.web.error.ErrorLocaleResolver());
    }

    private SseSink sink() {
        return new SseSink() {
            @Override
            public void send(String eventName, String json) {
                frames.add("event:" + eventName + "\ndata:" + json + "\n\n");
            }
        };
    }

    private static StreamEvent event(String id, ResponseType type, String content, boolean done) {
        StreamEvent evt = new StreamEvent(id, type, content, done);
        evt.setTimestamp(OffsetDateTime.now());
        return evt;
    }

    private static StreamBatch batch(List<StreamEvent> events, int nextOffset) {
        return new StreamBatch(new ArrayList<>(events), nextOffset);
    }

    /** 收到 {@code error}+done 后不再读下一个 offset。 */
    @Test
    void stopsPollingOnErrorDone() throws Exception {
        when(streamManager.getEvents(anyString(), anyString(), eq(0)))
                .thenReturn(batch(List.of(event("e1", ResponseType.ANSWER, "part1", false)), 1));
        when(streamManager.getEvents(anyString(), anyString(), eq(1)))
                .thenReturn(batch(List.of(event("e2", ResponseType.ERROR, "boom", true)), 2));
        // 修复前会继续读 offset=2；修复后不应触碰
        when(streamManager.getEvents(anyString(), anyString(), eq(2)))
                .thenReturn(batch(List.of(event("e3", ResponseType.COMPLETE, "", true)), 3));

        orchestrator.handleAgentEventsForSSE(
                sink(), SESSION_ID, MESSAGE_ID, REQUEST_ID,
                new SseStreamContext(), false, new StreamRewriter(null));

        verify(streamManager, never()).getEvents(anyString(), anyString(), eq(2));
        assertThat(frames).anyMatch(frame -> frame.contains("boom"));
    }

    /** STOP 的取消只由流泵发出一次，并写出 stop 帧。 */
    @Test
    void stopIsEmittedOnceAndFrameWritten() throws Exception {
        when(streamManager.getEvents(anyString(), anyString(), eq(0)))
                .thenReturn(batch(List.of(event("s1", ResponseType.STOP, "", true)), 1));
        SseStreamContext ctx = new SseStreamContext();
        EventBusInterface bus = mock(EventBusInterface.class);
        ctx.eventBus = bus;

        orchestrator.handleAgentEventsForSSE(
                sink(), SESSION_ID, MESSAGE_ID, REQUEST_ID,
                ctx, false, new StreamRewriter(null));

        assertThat(frames).anyMatch(frame -> frame.contains("Generation stopped by user"));
        assertThat(ctx.cancelled).isTrue();
        verify(bus, times(1)).emit(org.mockito.ArgumentMatchers.any());
    }

    /** 客户端断开后降级为无头监控：仍能检测 STOP 并取消。 */
    @Test
    void clientDisconnectDegradesToHeadlessAndStillCancels() throws Exception {
        when(streamManager.getEvents(anyString(), anyString(), eq(0)))
                .thenReturn(batch(List.of(event("a1", ResponseType.ANSWER, "part1", false)), 1));
        when(streamManager.getEvents(anyString(), anyString(), eq(1)))
                .thenReturn(batch(List.of(event("s1", ResponseType.STOP, "", true)), 2));
        SseStreamContext ctx = new SseStreamContext();
        EventBusInterface bus = mock(EventBusInterface.class);
        ctx.eventBus = bus;
        SseSink broken = new SseSink() {
            @Override
            public void send(String eventName, String json) throws java.io.IOException {
                throw new java.io.IOException("client gone");
            }
        };

        orchestrator.handleAgentEventsForSSE(
                broken, SESSION_ID, MESSAGE_ID, REQUEST_ID,
                ctx, false, new StreamRewriter(null));

        assertThat(ctx.cancelled).isTrue();
        verify(bus, times(1)).emit(org.mockito.ArgumentMatchers.any());
    }
}
