package com.ragagent.session.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.ragagent.framework.stream.StreamManager;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * follow-up 执行器的行为：正常完成、启动后异常自救、live-run 清理尽力而为。
 */
class SteerFollowUpRunnerTest {

    private final QaTurnFinalizer finalizer = mock(QaTurnFinalizer.class);
    private final StreamManager streamManager = mock(StreamManager.class);
    private final SteerFollowUpRunner runner = new SteerFollowUpRunner(finalizer, streamManager);

    @org.junit.jupiter.api.BeforeEach
    void runTenantCallbacksInline() {
        org.mockito.Mockito.doAnswer(inv -> {
            Runnable body = inv.getArgument(1);
            body.run();
            return null;
        }).when(finalizer).runWithTenant(any(), any());
    }

    private static QaRequestContext followUp() {
        QaRequestContext ctx = new QaRequestContext();
        ctx.sessionId = "5001";
        ctx.query = "跟进";
        ctx.userMessageId = "101";
        Session session = new Session();
        session.setTenantId(10002L);
        ctx.session = session;
        Message assistant = new Message();
        assistant.setId(201L);
        ctx.assistantMessage = assistant;
        return ctx;
    }

    @Test
    @DisplayName("正常执行：回调在虚拟线程收到同一上下文")
    void executesCallbackWithSameContext() {
        QaRequestContext ctx = followUp();
        AtomicReference<QaRequestContext> seen = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        runner.run(ctx, next -> {
            seen.set(next);
            done.countDown();
        });

        await().atMost(Duration.ofSeconds(5)).until(() -> done.getCount() == 0);
        assertThat(seen.get()).isSameAs(ctx);
        verify(finalizer, org.mockito.Mockito.never()).completeAssistantMessage(any(), any(), any(), any());
    }

    @Test
    @DisplayName("执行异常：完成半成品 assistant 并清 live-run")
    void recoversAfterExecutionFailure() {
        QaRequestContext ctx = followUp();

        runner.run(ctx, next -> {
            throw new IllegalStateException("boom");
        });

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            verify(finalizer).runWithTenant(eq(10002L), any());
            verify(finalizer).completeAssistantMessage(
                    eq(ctx.assistantMessage), eq("跟进"), eq("101"), eq(10002L));
            verify(streamManager).clearLiveRun("5001", "201");
        });
    }

    @Test
    @DisplayName("清理失败尽力而为：不吞掉已完成收尾")
    void cleanupFailureIsBestEffort() {
        QaRequestContext ctx = followUp();
        doThrow(new IllegalStateException("redis down"))
                .when(streamManager).clearLiveRun("5001", "201");

        runner.run(ctx, next -> {
            throw new IllegalStateException("boom");
        });

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                verify(finalizer).completeAssistantMessage(
                        eq(ctx.assistantMessage), eq("跟进"), eq("101"), eq(10002L)));
    }
}
