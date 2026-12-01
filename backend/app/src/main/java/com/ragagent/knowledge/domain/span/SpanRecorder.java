package com.ragagent.knowledge.domain.span;

import java.util.Map;

/**
 * span 记录端口：best-effort 记录 per-attempt 进度树。
 *
 * <p>纯契约面（不依赖 Spring/Repository）；实现位于
 * {@code com.ragagent.knowledge.task.span.IngestSpanRecorder}。service 与 task 两侧
 * 都只经本端口读写，保持 {@code service → domain.span} 与 {@code task → domain.span}
 * 的单向依赖。</p>
 */
public interface SpanRecorder {

    /** 分配 attempt + 建 running root。失败抛异常（调用方决定是否吞）。 */
    AttemptHandle openAttempt(String knowledgeId, long tenantId, String langfuseTraceId);

    boolean isAttemptSuperseded(String knowledgeId, int attempt);

    int latestAttempt(String knowledgeId);

    SpanRef beginStage(String knowledgeId, int attempt, String stage, Map<String, Object> input);

    SpanRef beginSubSpan(SpanRef parent, String name, String kind, Map<String, Object> input);

    void endSpan(SpanRef span, Map<String, Object> output);

    void failSpan(SpanRef span, String errorCode, String errorMessage, Throwable errorDetail);

    void skipSpan(SpanRef span, String reason);

    SpanRef lookupStage(String knowledgeId, int attempt, String stage);

    SpanRef lookupSpanByName(String knowledgeId, int attempt, String name);

    void finalizeAttempt(String knowledgeId, int attempt, String status, Map<String, Object> output,
            String errorCode, String errorMessage);

    void abortAttempt(String knowledgeId, int attempt, String errorCode, String errorMessage,
            String reason);
}
