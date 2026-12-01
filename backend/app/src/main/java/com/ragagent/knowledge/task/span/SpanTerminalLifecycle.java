package com.ragagent.knowledge.task.span;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.SpanRef;
import com.ragagent.knowledge.repository.KnowledgeSpanRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 通用终态：end / fail（行写与错误截断）/ skip + duration 计算（starts 缓存消费）。 */
@Component
class SpanTerminalLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SpanTerminalLifecycle.class);

    private final KnowledgeSpanRepository repo;
    private final SpanHeartbeat heartbeat;
    private final SpanStartCache startCache;

    SpanTerminalLifecycle(KnowledgeSpanRepository repo, SpanHeartbeat heartbeat,
                          SpanStartCache startCache) {
        this.repo = repo;
        this.heartbeat = heartbeat;
        this.startCache = startCache;
    }

    /** status=done + output + duration。 */
    void endSpan(SpanRef span, Map<String, Object> output) {
        if (span == null) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        long dur = durationSince(span, now);
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(span.knowledgeId);
        row.setTenantId(span.tenantId);
        row.setAttempt(span.attempt);
        row.setSpanId(span.spanId);
        row.setParentSpanId(span.parentSpanId);
        row.setName(span.name);
        row.setKind(span.kind);
        row.setStatus(KnowledgeProcessingSpan.STATUS_DONE);
        row.setOutput(output);
        row.setStartedAt(span.startedAt);
        row.setFinishedAt(now);
        row.setDurationMs(dur);
        SpanRowFactory.upsertQuiet(repo, row, "EndSpan", span.spanId, null);
        heartbeat.touch(span.knowledgeId, span.kind);
    }

    /** failed 行写入 + 错误截断（detail 8192 / message 1024）；级联由门面编排。 */
    void markFailed(SpanRef span, String errorCode, String errorMessage, Throwable errorDetail) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        long dur = durationSince(span, now);
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(span.knowledgeId);
        row.setTenantId(span.tenantId);
        row.setAttempt(span.attempt);
        row.setSpanId(span.spanId);
        row.setParentSpanId(span.parentSpanId);
        row.setName(span.name);
        row.setKind(span.kind);
        row.setStatus(KnowledgeProcessingSpan.STATUS_FAILED);
        row.setErrorCode(errorCode == null ? "" : errorCode.strip());
        row.setErrorMessage(SpanRowFactory.truncateMessage(errorMessage));
        row.setErrorDetail(SpanRowFactory.truncateDetail(errorDetail));
        row.setStartedAt(span.startedAt);
        row.setFinishedAt(now);
        row.setDurationMs(dur);
        SpanRowFactory.upsertQuiet(repo, row, "FailSpan", span.spanId, null);
    }

    /** 失败级联的子树清理（best-effort）。 */
    void cancelDescendants(SpanRef span, String reason) {
        try {
            repo.cancelDescendants(span.knowledgeId, span.attempt, span.spanId, reason);
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] cancel descendants failed span={}", span.spanId, e);
        }
    }

    /** skipped + reason（无 duration）。 */
    void skipSpan(SpanRef span, String reason) {
        if (span == null) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(span.knowledgeId);
        row.setTenantId(span.tenantId);
        row.setAttempt(span.attempt);
        row.setSpanId(span.spanId);
        row.setParentSpanId(span.parentSpanId);
        row.setName(span.name);
        row.setKind(span.kind);
        row.setStatus(KnowledgeProcessingSpan.STATUS_SKIPPED);
        row.setErrorMessage(reason);
        row.setStartedAt(span.startedAt);
        row.setFinishedAt(now);
        SpanRowFactory.upsertQuiet(repo, row, "SkipSpan", span.spanId, null);
        heartbeat.touch(span.knowledgeId, span.kind);
    }

    /** duration 计算：优先进程内 starts 缓存，回退 handle 的 startedAt（跨进程调用）。 */
    private long durationSince(SpanRef span, OffsetDateTime now) {
        OffsetDateTime start = startCache.take(span.spanId);
        if (start != null) {
            return now.toInstant().toEpochMilli() - start.toInstant().toEpochMilli();
        }
        if (span.startedAt != null) {
            return now.toInstant().toEpochMilli() - span.startedAt.toInstant().toEpochMilli();
        }
        return 0;
    }
}
