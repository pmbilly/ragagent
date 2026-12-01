package com.ragagent.knowledge.task.span;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.AttemptHandle;
import com.ragagent.knowledge.domain.span.SpanRef;
import com.ragagent.knowledge.repository.KnowledgeSpanRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** attempt 生命周期：open / latest / superseded / finalize / abort（root 行）。 */
@Component
class SpanAttemptLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SpanAttemptLifecycle.class);

    private final KnowledgeSpanRepository repo;
    private final SpanHeartbeat heartbeat;
    private final SpanStartCache startCache;

    SpanAttemptLifecycle(KnowledgeSpanRepository repo, SpanHeartbeat heartbeat,
                         SpanStartCache startCache) {
        this.repo = repo;
        this.heartbeat = heartbeat;
        this.startCache = startCache;
    }

    /** 分配 attempt + 建 running root。失败抛异常（调用方决定是否吞）。 */
    AttemptHandle openAttempt(String knowledgeId, long tenantId, String langfuseTraceId) {
        int attempt = repo.nextAttempt(knowledgeId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String rootId = SpanRowFactory.newSpanId();
        Map<String, Object> meta = new LinkedHashMap<>();
        if (langfuseTraceId != null && !langfuseTraceId.isEmpty()) {
            meta.put("langfuse_trace_id", langfuseTraceId);
        }
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(knowledgeId);
        row.setTenantId(tenantId);
        row.setAttempt(attempt);
        row.setSpanId(rootId);
        row.setName("knowledge_processing");
        row.setKind(KnowledgeProcessingSpan.KIND_ROOT);
        row.setStatus(KnowledgeProcessingSpan.STATUS_RUNNING);
        row.setMetadata(meta);
        row.setStartedAt(now);
        try {
            repo.upsert(row);
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] OpenAttempt failed kid={}", knowledgeId, e);
            throw e;
        }
        startCache.record(rootId, now);
        heartbeat.touch(knowledgeId, KnowledgeProcessingSpan.KIND_ROOT);
        SpanRef handle = new SpanRef();
        handle.knowledgeId = knowledgeId;
        handle.tenantId = tenantId;
        handle.attempt = attempt;
        handle.spanId = rootId;
        handle.name = "knowledge_processing";
        handle.kind = KnowledgeProcessingSpan.KIND_ROOT;
        handle.status = KnowledgeProcessingSpan.STATUS_RUNNING;
        handle.startedAt = now;
        return new AttemptHandle(handle, attempt);
    }

    /**
     * attempt ≤ 0 或 knowledge
     * 为空 → false（早期版本的在飞任务不判取代）；否则比 {@link #latestAttempt} 更大即被取代。
     */
    boolean isAttemptSuperseded(String knowledgeId, int attempt) {
        if (attempt <= 0 || knowledgeId == null || knowledgeId.isEmpty()) {
            return false;
        }
        return latestAttempt(knowledgeId) > attempt;
    }

    /** 失败吞成 0。 */
    int latestAttempt(String knowledgeId) {
        try {
            return repo.latestAttempt(knowledgeId);
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] LatestAttempt failed kid={}", knowledgeId, e);
            return 0;
        }
    }

    /**
     * root 幂等收口（done/failed/cancelled/skipped
     * 已是终态则 no-op）；duration 从持久化行的 started_at 重算（不吃进程内缓存）。
     */
    void finalizeAttempt(String knowledgeId, int attempt, String status,
                         Map<String, Object> output, String errorCode,
                         String errorMessage) {
        if (knowledgeId == null || knowledgeId.isEmpty() || attempt <= 0) {
            return;
        }
        String effectiveStatus = status == null || status.isEmpty()
                ? KnowledgeProcessingSpan.STATUS_DONE : status;
        List<KnowledgeProcessingSpan> rows;
        try {
            rows = repo.listByAttempt(knowledgeId, attempt);
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] FinalizeAttempt list failed kid={} attempt={}", knowledgeId, attempt, e);
            return;
        }
        KnowledgeProcessingSpan root = null;
        for (KnowledgeProcessingSpan r : rows) {
            if (KnowledgeProcessingSpan.KIND_ROOT.equals(r.getKind())) {
                root = r;
                break;
            }
        }
        if (root == null || isTerminal(root.getStatus())) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        long dur = 0;
        if (root.getStartedAt() != null) {
            dur = now.toInstant().toEpochMilli() - root.getStartedAt().toInstant().toEpochMilli();
        }
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(root.getKnowledgeId());
        row.setTenantId(root.getTenantId());
        row.setAttempt(root.getAttempt());
        row.setSpanId(root.getSpanId());
        row.setParentSpanId(root.getParentSpanId());
        row.setName(root.getName());
        row.setKind(root.getKind());
        row.setStatus(effectiveStatus);
        row.setInput(root.getInput());
        row.setOutput(output);
        row.setMetadata(root.getMetadata());
        row.setErrorCode(errorCode == null ? "" : errorCode.strip());
        row.setErrorMessage(SpanRowFactory.truncateMessage(errorMessage));
        row.setStartedAt(root.getStartedAt());
        row.setFinishedAt(now);
        row.setDurationMs(dur);
        if (!SpanRowFactory.upsertQuiet(repo, row, "FinalizeAttempt", knowledgeId, null)) {
            return;
        }
        heartbeat.touch(knowledgeId, KnowledgeProcessingSpan.KIND_ROOT);
    }

    private static boolean isTerminal(String status) {
        return KnowledgeProcessingSpan.STATUS_DONE.equals(status)
                || KnowledgeProcessingSpan.STATUS_FAILED.equals(status)
                || KnowledgeProcessingSpan.STATUS_CANCELLED.equals(status)
                || KnowledgeProcessingSpan.STATUS_SKIPPED.equals(status);
    }

    /**
     * 平扫全部非终态行 → 收口 root 为 cancelled（不等 BFS）：
     * fan-out 阶段的子 span 会在父已 done 后仍 running。
     */
    void abortAttempt(String knowledgeId, int attempt, String errorCode,
                      String errorMessage, String reason) {
        if (knowledgeId == null || knowledgeId.isEmpty() || attempt <= 0) {
            return;
        }
        String effectiveReason = reason == null || reason.isEmpty() ? "user cancelled" : reason;
        String effectiveCode = errorCode == null || errorCode.isEmpty()
                ? "USER_CANCELLED" : errorCode;
        try {
            long n = repo.cancelAllOpenSpans(knowledgeId, attempt, effectiveCode, effectiveReason);
            if (n > 0) {
                log.info("[SpanRecorder] AbortAttempt swept {} open span(s) for kid={} attempt={}",
                        n, knowledgeId, attempt);
            }
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] AbortAttempt sweep failed kid={} attempt={}", knowledgeId, attempt, e);
        }
        finalizeAttempt(knowledgeId, attempt, KnowledgeProcessingSpan.STATUS_CANCELLED,
                null, effectiveCode, errorMessage);
    }
}
