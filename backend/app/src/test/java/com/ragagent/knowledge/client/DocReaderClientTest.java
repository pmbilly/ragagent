package com.ragagent.knowledge.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.knowledge.config.DocReaderProperties;
import docreader.DocReaderGrpc;
import docreader.Docreader;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * DocReader 客户端流路径的失败语义（整改方案 K3）。
 *
 * <p>三处缺口（修复前实测红）：① 异步 UNIMPLEMENTED 被 {@code onError} 丢弃 ⇒ 不回退 unary；
 * ② meta 后错误被吞 ⇒ 返回"部分成功"；③ 超时只表现为误导性的 "first frame missing meta"。
 * 测试用真实 Netty 回环端口 + 假 DocReader 服务，覆盖真实客户端路径（不 mock 通道）。</p>
 */
class DocReaderClientTest {

    private Server server;
    private Server server2;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.shutdownNow();
        }
        if (server2 != null) {
            server2.shutdownNow();
        }
    }

    @Test
    @DisplayName("正常流：首帧 meta → markdown 返回（回归）")
    void streamReturnsMetaMarkdown() throws Exception {
        DocReaderClient client = start(FakeDocReader.normal("stream-markdown"), Duration.ofSeconds(10));

        DocReaderClient.ParseResult result = client.read(new byte[] {1, 2, 3}, "a.pdf", "pdf", "t", null);

        assertThat(result.markdown()).isEqualTo("stream-markdown");
    }

    @Test
    @DisplayName("异步 UNIMPLEMENTED：回退 unary Read（修复前抛 first frame missing meta）")
    void asyncUnimplementedFallsBackToUnary() throws Exception {
        FakeDocReader fake = new FakeDocReader();
        fake.implementStream = false;
        fake.unaryMarkdown = "unary-markdown";
        DocReaderClient client = start(fake, Duration.ofSeconds(10));

        DocReaderClient.ParseResult result = client.read(new byte[] {1, 2, 3}, "a.pdf", "pdf", "t", null);

        assertThat(result.markdown()).isEqualTo("unary-markdown");
    }

    @Test
    @DisplayName("meta 后错误：必须上报，不得返回部分成功（修复前返回成功）")
    void errorAfterMetaPropagates() throws IOException {
        FakeDocReader fake = FakeDocReader.normal("partial-markdown");
        fake.streamError = Status.INTERNAL.withDescription("boom");
        DocReaderClient client = start(fake, Duration.ofSeconds(10));

        assertThatThrownBy(() -> client.read(new byte[] {1, 2, 3}, "a.pdf", "pdf", "t", null))
                .isInstanceOf(StatusRuntimeException.class)
                .hasMessageContaining("boom");
    }

    @Test
    @DisplayName("超时：deadline 到期的真实状态上报（修复前是误导性的 missing meta）")
    void deadlineExceededPropagates() throws IOException {
        FakeDocReader fake = new FakeDocReader();
        fake.hangStream = true;
        DocReaderClient client = start(fake, Duration.ofMillis(300));

        assertThatThrownBy(() -> client.read(new byte[] {1, 2, 3}, "a.pdf", "pdf", "t", null))
                .isInstanceOf(StatusRuntimeException.class)
                .satisfies(e -> assertThat(((StatusRuntimeException) e).getStatus().getCode())
                        .isEqualTo(Status.Code.DEADLINE_EXCEEDED));
    }

    @Test
    @DisplayName("空流（无 meta）：仍按既有语义拒绝（回归）")
    void emptyStreamWithoutMetaRejected() throws IOException {
        DocReaderClient client = start(new FakeDocReader(), Duration.ofSeconds(10));

        assertThatThrownBy(() -> client.read(new byte[] {1, 2, 3}, "a.pdf", "pdf", "t", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing meta");
    }

    @Test
    @DisplayName("Bean 销毁：channel 被关闭（修复前无任何关闭路径，event loop 泄漏）")
    void shutdownClosesChannel() throws IOException {
        DocReaderClient client = start(FakeDocReader.normal("x"), Duration.ofSeconds(10));

        client.shutdown();

        assertThat(client.channelForTest().isShutdown()).isTrue();
    }

    @Test
    @DisplayName("reconnect：换绑新 channel 并关闭旧的（修复前旧 channel 泄漏）")
    void reconnectClosesOldChannel() throws IOException {
        DocReaderClient client = start(FakeDocReader.normal("a"), Duration.ofSeconds(10));
        ManagedChannel old = client.channelForTest();

        server2 = NettyServerBuilder.forPort(0).addService(FakeDocReader.normal("b")).build().start();
        client.reconnect("localhost:" + server2.getPort());

        assertThat(old.isShutdown()).as("旧 channel 必须被关闭").isTrue();
        assertThat(client.channelForTest()).isNotSameAs(old);
        assertThat(client.channelForTest().isShutdown()).isFalse();
        // 新通道可用：listEngines 走新 stub 正常返回
        assertThat(client.listEngines(java.util.Map.of())).isEmpty();
    }

    @Test
    @DisplayName("reconnect 探活失败：新 channel 不得泄漏，且原 channel 不受影响")
    void failedReconnectLeaksNoChannel() throws Exception {
        DocReaderClient client = start(FakeDocReader.normal("a"), Duration.ofSeconds(10));
        ManagedChannel before = client.channelForTest();

        // 无人监听的端口：探活必失败
        int closedPort;
        try (var probe = new java.net.ServerSocket(0)) {
            closedPort = probe.getLocalPort();
        }
        assertThatThrownBy(() -> client.reconnect("localhost:" + closedPort))
                .isInstanceOf(IllegalStateException.class);

        assertThat(client.channelForTest()).isSameAs(before);
        assertThat(before.isShutdown()).isFalse();
        DocReaderClient.ParseResult result = client.read(new byte[] {1}, "a.pdf", "pdf", "t", null);
        assertThat(result.markdown()).isEqualTo("a");
    }

    private DocReaderClient start(FakeDocReader fake, Duration timeout) throws IOException {
        server = NettyServerBuilder.forPort(0).addService(fake).build().start();
        DocReaderProperties properties =
                new DocReaderProperties("localhost:" + server.getPort(), "grpc");
        return new DocReaderClient(properties, timeout);
    }

    /** 假 DocReader：默认空流；normal() 发一张 meta 帧；可配置流错误 / 挂起 / 不实现流。 */
    static final class FakeDocReader extends DocReaderGrpc.DocReaderImplBase {
        final List<Docreader.ReadStreamResponse> frames = new ArrayList<>();
        String unaryMarkdown = "unary-default";
        Status streamError;
        boolean implementStream = true;
        boolean hangStream;

        static FakeDocReader normal(String markdown) {
            FakeDocReader fake = new FakeDocReader();
            fake.frames.add(Docreader.ReadStreamResponse.newBuilder()
                    .setMeta(Docreader.ReadStreamMeta.newBuilder().setMarkdownContent(markdown))
                    .build());
            return fake;
        }

        @Override
        public void read(Docreader.ReadRequest request,
                StreamObserver<Docreader.ReadResponse> responseObserver) {
            responseObserver.onNext(Docreader.ReadResponse.newBuilder()
                    .setMarkdownContent(unaryMarkdown).build());
            responseObserver.onCompleted();
        }

        @Override
        public void listEngines(Docreader.ListEnginesRequest request,
                StreamObserver<Docreader.ListEnginesResponse> responseObserver) {
            responseObserver.onNext(Docreader.ListEnginesResponse.newBuilder().build());
            responseObserver.onCompleted();
        }

        @Override
        public void readStream(Docreader.ReadRequest request,
                StreamObserver<Docreader.ReadStreamResponse> responseObserver) {
            if (!implementStream) {
                responseObserver.onError(
                        Status.UNIMPLEMENTED.withDescription("stream not supported").asRuntimeException());
                return;
            }
            if (hangStream) {
                return; // 不响应：等 deadline
            }
            for (Docreader.ReadStreamResponse frame : frames) {
                responseObserver.onNext(frame);
            }
            if (streamError != null) {
                responseObserver.onError(streamError.asRuntimeException());
            } else {
                responseObserver.onCompleted();
            }
        }
    }
}
