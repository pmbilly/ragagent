package com.ragagent.knowledge.task.span;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

    private static final String KID = "kid-1";
    private static final int ATTEMPT = 1;

    private KnowledgeSpanRepository repo;
    private SpanHeartbeat heartbeat;
    private IngestSpanRecorder recorder;

    @BeforeEach
    void setUp() {
        repo = mock(KnowledgeSpanRepository.class);
        heartbeat = mock(SpanHeartbeat.class);
        recorder = new IngestSpanRecorder(repo, heartbeat);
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
