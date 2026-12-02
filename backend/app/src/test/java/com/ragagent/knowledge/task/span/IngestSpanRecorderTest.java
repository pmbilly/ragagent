package com.ragagent.knowledge.task.span;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.SpanRef;
import com.ragagent.knowledge.repository.KnowledgeSpanRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** span 记录器的敏感行为：best-effort、级联取消与 duration 缓存。 */
class IngestSpanRecorderTest {

    private static final long KID = 1001L;
    private static final int ATTEMPT = 1;

    private KnowledgeSpanRepository repo;
    private SpanHeartbeat heartbeat;
    private IngestSpanRecorder recorder;

    @BeforeEach
    void setUp() {
        repo = mock(KnowledgeSpanRepository.class);
        heartbeat = mock(SpanHeartbeat.class);
        SpanStartCache startCache = new SpanStartCache();
        recorder = new IngestSpanRecorder(
                new SpanAttemptLifecycle(repo, heartbeat, startCache),
                new SpanStageLifecycle(repo, heartbeat, startCache),
                new SpanSubSpanLifecycle(repo, heartbeat, startCache),
                new SpanTerminalLifecycle(repo, heartbeat, startCache),
                heartbeat);
    }

    @Test
    @DisplayName("best-effort：写 span 失败只返回 null，不向处理链抛错")
    void beginStageFailureIsSwallowed() {
        when(repo.listByAttempt(KID, ATTEMPT)).thenReturn(List.of());
        doThrow(new RuntimeException("db down")).when(repo).upsert(any());

        assertThat(recorder.beginStage(KID, ATTEMPT,
                KnowledgeProcessingSpan.STAGE_CHUNKING, Map.of())).isNull();
    }

    @Test
    @DisplayName("openAttempt 失败向上抛（调用方决定是否吞）")
    void openAttemptFailurePropagates() {
        when(repo.nextAttempt(KID)).thenReturn(ATTEMPT);
        doThrow(new RuntimeException("db down")).when(repo).upsert(any());

        assertThatThrownBy(() -> recorder.openAttempt(KID, 10002L, "trace-1"))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("stage 失败：取消依赖闭包 + 收口 root，已完成的上游不动")
    void failedStageCancelsDependentClosure() {
        KnowledgeProcessingSpan root = row("root-1", KnowledgeProcessingSpan.KIND_ROOT,
                KnowledgeProcessingSpan.STATUS_RUNNING, "knowledge_processing");
        KnowledgeProcessingSpan docReader = row("doc-1", KnowledgeProcessingSpan.KIND_STAGE,
                KnowledgeProcessingSpan.STATUS_DONE, KnowledgeProcessingSpan.STAGE_DOC_READER);
        KnowledgeProcessingSpan chunking = row("chunk-1", KnowledgeProcessingSpan.KIND_STAGE,
                KnowledgeProcessingSpan.STATUS_RUNNING, KnowledgeProcessingSpan.STAGE_CHUNKING);
        KnowledgeProcessingSpan embedding = row("embed-1", KnowledgeProcessingSpan.KIND_STAGE,
                KnowledgeProcessingSpan.STATUS_RUNNING, KnowledgeProcessingSpan.STAGE_EMBEDDING);
        KnowledgeProcessingSpan multimodal = row("mm-1", KnowledgeProcessingSpan.KIND_STAGE,
                KnowledgeProcessingSpan.STATUS_PENDING, KnowledgeProcessingSpan.STAGE_MULTIMODAL);
        KnowledgeProcessingSpan post = row("post-1", KnowledgeProcessingSpan.KIND_STAGE,
                KnowledgeProcessingSpan.STATUS_PENDING, KnowledgeProcessingSpan.STAGE_POST_PROCESS);
        when(repo.listByAttempt(KID, ATTEMPT))
                .thenReturn(List.of(root, docReader, chunking, embedding, multimodal, post));

        recorder.failSpan(handle("chunk-1", KnowledgeProcessingSpan.STAGE_CHUNKING),
                "E_PROC", "boom", null);

        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                "chunk-1".equals(r.getSpanId())
                        && KnowledgeProcessingSpan.STATUS_FAILED.equals(r.getStatus())));
        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                "embed-1".equals(r.getSpanId())
                        && KnowledgeProcessingSpan.STATUS_CANCELLED.equals(r.getStatus())));
        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                "mm-1".equals(r.getSpanId())
                        && KnowledgeProcessingSpan.STATUS_CANCELLED.equals(r.getStatus())));
        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                "post-1".equals(r.getSpanId())
                        && KnowledgeProcessingSpan.STATUS_CANCELLED.equals(r.getStatus())));
        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                "root-1".equals(r.getSpanId())
                        && KnowledgeProcessingSpan.STATUS_FAILED.equals(r.getStatus())));
        verify(repo).cancelDescendants(KID, ATTEMPT, "chunk-1",
                "upstream chunking failed (E_PROC)");
        verify(repo, never()).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                "doc-1".equals(r.getSpanId())
                        && KnowledgeProcessingSpan.STATUS_CANCELLED.equals(r.getStatus())));
    }

    @Test
    @DisplayName("endSpan 使用进程内起始时间算 duration，并推进 stage 心跳")
    void endSpanUsesCachedStart() {
        when(repo.listByAttempt(KID, ATTEMPT)).thenReturn(List.of());

        SpanRef span = recorder.beginStage(KID, ATTEMPT,
                KnowledgeProcessingSpan.STAGE_CHUNKING, Map.of());
        recorder.endSpan(span, Map.of("chunks", 3));

        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                KnowledgeProcessingSpan.STATUS_DONE.equals(r.getStatus())
                        && r.getDurationMs() >= 0));
        verify(heartbeat, times(2)).touch(KID, KnowledgeProcessingSpan.KIND_STAGE);
    }

    @Test
    @DisplayName("openAttempt：建 ROOT 行（attempt 编号 + langfuse metadata）并记心跳")
    void openAttemptCreatesRunningRoot() {
        when(repo.nextAttempt(KID)).thenReturn(7);

        var handle = recorder.openAttempt(KID, 10002L, "trace-1");

        assertThat(handle.attempt()).isEqualTo(7);
        assertThat(handle.root().spanId).isNotBlank();
        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                KnowledgeProcessingSpan.KIND_ROOT.equals(r.getKind())
                        && KnowledgeProcessingSpan.STATUS_RUNNING.equals(r.getStatus())
                        && r.getAttempt() == 7
                        && "knowledge_processing".equals(r.getName())
                        && "trace-1".equals(r.getMetadata().get("langfuse_trace_id"))));
        verify(heartbeat).touch(KID, KnowledgeProcessingSpan.KIND_ROOT);
    }

    @Test
    @DisplayName("latestAttempt 失败吞成 0；superseded 判定只比代际")
    void latestAttemptFailsClosedToZero() {
        doThrow(new RuntimeException("db down")).when(repo).latestAttempt(KID);
        assertThat(recorder.latestAttempt(KID)).isZero();

        doReturn(5).when(repo).latestAttempt(KID);
        assertThat(recorder.isAttemptSuperseded(KID, 3)).isTrue();
        assertThat(recorder.isAttemptSuperseded(KID, 5)).isFalse();
        assertThat(recorder.isAttemptSuperseded(KID, 0)).isFalse();
    }

    @Test
    @DisplayName("同名 stage 重入：复用原 span_id，重置 running 与本次输入")
    void beginStageReenterReusesSpanId() {
        KnowledgeProcessingSpan root = row("root-1", KnowledgeProcessingSpan.KIND_ROOT,
                KnowledgeProcessingSpan.STATUS_RUNNING, "knowledge_processing");
        KnowledgeProcessingSpan existing = row("chunk-1", KnowledgeProcessingSpan.KIND_STAGE,
                KnowledgeProcessingSpan.STATUS_FAILED, KnowledgeProcessingSpan.STAGE_CHUNKING);
        when(repo.listByAttempt(KID, ATTEMPT)).thenReturn(List.of(root, existing));

        SpanRef span = recorder.beginStage(KID, ATTEMPT,
                KnowledgeProcessingSpan.STAGE_CHUNKING, Map.of("k", "v"));

        assertThat(span.spanId).isEqualTo("chunk-1");
        assertThat(span.status).isEqualTo(KnowledgeProcessingSpan.STATUS_RUNNING);
        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                "chunk-1".equals(r.getSpanId())
                        && KnowledgeProcessingSpan.STATUS_RUNNING.equals(r.getStatus())
                        && "v".equals(String.valueOf(r.getInput().get("k")))));
        verify(heartbeat).touch(KID, KnowledgeProcessingSpan.KIND_STAGE);
    }

    @Test
    @DisplayName("无 root 时 beginStage 记录 rootless 行（parent 空、tenant 0）")
    void beginStageWithoutRootRecordsRootless() {
        when(repo.listByAttempt(KID, ATTEMPT)).thenReturn(List.of());

        SpanRef span = recorder.beginStage(KID, ATTEMPT,
                KnowledgeProcessingSpan.STAGE_CHUNKING, Map.of());

        assertThat(span).isNotNull();
        assertThat(span.parentSpanId).isEmpty();
        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                KnowledgeProcessingSpan.KIND_STAGE.equals(r.getKind())
                        && (r.getParentSpanId() == null || r.getParentSpanId().isEmpty())));
    }

    @Test
    @DisplayName("依赖阶段级联：每个被取消的依赖阶段同时清其子树")
    void dependentStagesAlsoCancelTheirDescendants() {
        KnowledgeProcessingSpan root = row("root-1", KnowledgeProcessingSpan.KIND_ROOT,
                KnowledgeProcessingSpan.STATUS_RUNNING, "knowledge_processing");
        KnowledgeProcessingSpan embedding = row("embed-1", KnowledgeProcessingSpan.KIND_STAGE,
                KnowledgeProcessingSpan.STATUS_RUNNING, KnowledgeProcessingSpan.STAGE_EMBEDDING);
        when(repo.listByAttempt(KID, ATTEMPT)).thenReturn(List.of(root, embedding));

        recorder.failSpan(handle("chunk-1", KnowledgeProcessingSpan.STAGE_CHUNKING),
                "E", "m", null);

        verify(repo).cancelDescendants(KID, ATTEMPT, "embed-1",
                "upstream chunking failed (E)");
    }

    @Test
    @DisplayName("skipSpan：落 skipped 行（无 duration）并推进心跳")
    void skipSpanWritesSkippedRow() {
        recorder.skipSpan(handle("chunk-1", KnowledgeProcessingSpan.STAGE_CHUNKING), "not needed");

        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                KnowledgeProcessingSpan.STATUS_SKIPPED.equals(r.getStatus())
                        && "not needed".equals(r.getErrorMessage())
                        && r.getDurationMs() == 0));
        verify(heartbeat).touch(KID, KnowledgeProcessingSpan.KIND_STAGE);
    }

    @Test
    @DisplayName("failSpan best-effort：存储层异常不向处理链抛错")
    void failSpanSwallowsStorageFailures() {
        doThrow(new RuntimeException("db down")).when(repo).upsert(any());
        doThrow(new RuntimeException("db down")).when(repo)
                .cancelDescendants(anyLong(), anyInt(), any(), any());
        when(repo.listByAttempt(KID, ATTEMPT)).thenReturn(List.of());

        org.assertj.core.api.Assertions.assertThatCode(() ->
                recorder.failSpan(handle("chunk-1", KnowledgeProcessingSpan.STAGE_CHUNKING),
                        "E", "m", null)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("failSpan 错误文本截断：message 1024 / detail 8192")
    void failSpanTruncatesErrorTexts() {
        String longMessage = "m".repeat(2000);
        String longDetail = "d".repeat(10000);

        recorder.failSpan(handle("chunk-1", KnowledgeProcessingSpan.STAGE_CHUNKING),
                "E", longMessage, new RuntimeException(longDetail));

        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                r.getErrorMessage().length() == 1024
                        && r.getErrorDetail().length() == 8192));
    }

    @Test
    @DisplayName("超长 span 名称按码点截断并追加 hash 后缀")
    void fitSpanNameTruncatesByCodePoints() {
        String longName = "长".repeat(300);
        String fitted = IngestSpanRecorder.fitSpanName(longName);

        assertThat(fitted.codePointCount(0, fitted.length())).isEqualTo(255);
        assertThat(fitted).contains("~");
    }

    @Test
    @DisplayName("finalizeAttempt 幂等：root 已是终态则不再写")
    void finalizeAttemptIsIdempotentOnTerminalRoot() {
        KnowledgeProcessingSpan root = row("root-1", KnowledgeProcessingSpan.KIND_ROOT,
                KnowledgeProcessingSpan.STATUS_DONE, "knowledge_processing");
        when(repo.listByAttempt(KID, ATTEMPT)).thenReturn(List.of(root));

        recorder.finalizeAttempt(KID, ATTEMPT, KnowledgeProcessingSpan.STATUS_FAILED,
                null, "E", "m");

        verify(repo, never()).upsert(any());
    }

    @Test
    @DisplayName("abortAttempt：平扫未终态行并把 root 收口为 cancelled")
    void abortAttemptSweepsAndFinalizesRoot() {
        KnowledgeProcessingSpan root = row("root-1", KnowledgeProcessingSpan.KIND_ROOT,
                KnowledgeProcessingSpan.STATUS_RUNNING, "knowledge_processing");
        when(repo.listByAttempt(KID, ATTEMPT)).thenReturn(List.of(root));
        when(repo.cancelAllOpenSpans(KID, ATTEMPT, "USER_CANCELLED", "user stop"))
                .thenReturn(3L);

        recorder.abortAttempt(KID, ATTEMPT, "USER_CANCELLED", "cancelled by user", "user stop");

        verify(repo).cancelAllOpenSpans(KID, ATTEMPT, "USER_CANCELLED", "user stop");
        verify(repo).upsert(org.mockito.ArgumentMatchers.argThat(r ->
                "root-1".equals(r.getSpanId())
                        && KnowledgeProcessingSpan.STATUS_CANCELLED.equals(r.getStatus())));
    }

    private static SpanRef handle(String spanId, String name) {
        SpanRef handle = new SpanRef();
        handle.knowledgeId = KID;
        handle.tenantId = 10002L;
        handle.attempt = ATTEMPT;
        handle.spanId = spanId;
        handle.parentSpanId = "root-1";
        handle.name = name;
        handle.kind = KnowledgeProcessingSpan.KIND_STAGE;
        handle.status = KnowledgeProcessingSpan.STATUS_RUNNING;
        handle.startedAt = OffsetDateTime.now(ZoneOffset.UTC);
        return handle;
    }

    private static KnowledgeProcessingSpan row(String spanId, String kind, String status,
            String name) {
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(KID);
        row.setTenantId(10002L);
        row.setAttempt(ATTEMPT);
        row.setSpanId(spanId);
        row.setParentSpanId("root-1");
        row.setName(name);
        row.setKind(kind);
        row.setStatus(status);
        row.setStartedAt(OffsetDateTime.now(ZoneOffset.UTC));
        return row;
    }
}
