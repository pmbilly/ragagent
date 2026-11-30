package com.ragagent.modelruntime.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.StreamResponse;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code ChatStream.close()} 契约：关闭后的消费者立即解阻塞，且关闭幂等、钩子只跑一次。
 *
 * <p>E0 表征测试：后续拆 ThinkPhase 的 ModelStreamPump / CancellationWatch 时，
 * “用户取消 → 关模型流 → 消费线程退出”这条路径的行为由此固定。</p>
 */
class ChatStreamCloseContractTest {

    @Test
    @DisplayName("QueuedChatStream：close 让阻塞中的 take() 立即拿到终态帧")
    void queuedCloseUnblocksConsumer() throws Exception {
        QueuedChatStream stream = new QueuedChatStream(null);
        AtomicReference<StreamResponse> taken = new AtomicReference<>();
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        Thread consumer = new Thread(() -> {
            blocked.countDown();
            try {
                taken.set(stream.take());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            released.countDown();
        });
        consumer.start();
        assertThat(blocked.await(1, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(50);

        stream.close();

        assertThat(released.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(taken.get()).isNotNull();
        assertThat(taken.get().isDone()).isTrue();
        assertThat(stream.isClosed()).isTrue();
        consumer.join(1000);
    }

    @Test
    @DisplayName("SyncChatStream：close 让阻塞中的 take() 立即拿到终态帧")
    void syncCloseUnblocksConsumer() throws Exception {
        SyncChatStream stream = new SyncChatStream(null);
        AtomicReference<StreamResponse> taken = new AtomicReference<>();
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        Thread consumer = new Thread(() -> {
            blocked.countDown();
            try {
                taken.set(stream.take());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            released.countDown();
        });
        consumer.start();
        assertThat(blocked.await(1, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(50);

        stream.close();

        assertThat(released.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(taken.get()).isNotNull();
        assertThat(taken.get().isDone()).isTrue();
        assertThat(stream.isClosed()).isTrue();
        consumer.join(1000);
    }

    @Test
    @DisplayName("关闭幂等：钩子只跑一次，重复 close 不再补帧")
    void closeIsIdempotent() {
        AtomicInteger hooks = new AtomicInteger();
        QueuedChatStream stream = new QueuedChatStream(hooks::incrementAndGet);

        stream.close();
        stream.close();
        stream.close();

        assertThat(hooks.get()).isEqualTo(1);
        assertThat(stream.isClosed()).isTrue();
        assertThat((ChatStream) stream).isNotNull();
        assertThat(stream).hasSize(1);
    }

    @Test
    @DisplayName("钩子异常不穿透：close 仍返回且流标记为已关闭")
    void closeHookFailureIsSwallowed() {
        QueuedChatStream stream = new QueuedChatStream(() -> {
            throw new IllegalStateException("boom");
        });

        stream.close();

        assertThat(stream.isClosed()).isTrue();
        assertThat(stream).hasSize(1);
    }
}
