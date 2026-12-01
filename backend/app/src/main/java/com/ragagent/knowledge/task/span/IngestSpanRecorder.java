package com.ragagent.knowledge.task.span;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.AttemptHandle;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.domain.span.SpanRef;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 处理管道面向的 per-attempt 进度树记录门面（root / stage / subspan / generation，Langfuse 词汇）。
 *
 * <p><b>生命周期</b>：{@link #openAttempt} 建 root → {@link #beginStage}（每 attempt 的
 * 5 个 canonical 阶段）→ {@link #endSpan}/{@link #failSpan}/{@link #skipSpan}；
 * {@link #finalizeAttempt}/{@link #abortAttempt} 收口 root。</p>
 *
 * <p><b>全部操作 best-effort</b>：DB 错误只记日志并吞掉（追踪器抖动绝不破坏处理管道）；
 * knowledge.parse_status 始终是完成状态的权威来源。</p>
 *
 * <p>职责边界：attempt 生命周期在 {@link SpanAttemptLifecycle}、stage 在
 * {@link SpanStageLifecycle}、subspan 在 {@link SpanSubSpanLifecycle}、终态在
 * {@link SpanTerminalLifecycle}；本门面只做端口委托与失败级联的跨阶段编排
 * （CancelDescendants → 依赖阶段级联 → MAIN 失败收口 root）。</p>
 */
@Component
public class IngestSpanRecorder implements SpanRecorder {

    private final SpanAttemptLifecycle attemptLifecycle;
    private final SpanStageLifecycle stageLifecycle;
    private final SpanSubSpanLifecycle subSpanLifecycle;
    private final SpanTerminalLifecycle terminalLifecycle;
    private final SpanHeartbeat heartbeat;

    public IngestSpanRecorder(SpanAttemptLifecycle attemptLifecycle,
                              SpanStageLifecycle stageLifecycle,
                              SpanSubSpanLifecycle subSpanLifecycle,
                              SpanTerminalLifecycle terminalLifecycle,
                              SpanHeartbeat heartbeat) {
        this.attemptLifecycle = attemptLifecycle;
        this.stageLifecycle = stageLifecycle;
        this.subSpanLifecycle = subSpanLifecycle;
        this.terminalLifecycle = terminalLifecycle;
        this.heartbeat = heartbeat;
    }

    /** 名称截断入口（实现见 {@link SpanRowFactory#fitSpanName}）。 */
    public static String fitSpanName(String name) {
        return SpanRowFactory.fitSpanName(name);
    }

    @Override
    public AttemptHandle openAttempt(String knowledgeId, long tenantId, String langfuseTraceId) {
        return attemptLifecycle.openAttempt(knowledgeId, tenantId, langfuseTraceId);
    }

    @Override
    public boolean isAttemptSuperseded(String knowledgeId, int attempt) {
        return attemptLifecycle.isAttemptSuperseded(knowledgeId, attempt);
    }

    @Override
    public int latestAttempt(String knowledgeId) {
        return attemptLifecycle.latestAttempt(knowledgeId);
    }

    @Override
    public SpanRef beginStage(String knowledgeId, int attempt, String stage,
                              Map<String, Object> input) {
        return stageLifecycle.beginStage(knowledgeId, attempt, stage, input);
    }

    @Override
    public SpanRef beginSubSpan(SpanRef parent, String name, String kind,
                                Map<String, Object> input) {
        return subSpanLifecycle.beginSubSpan(parent, name, kind, input);
    }

    @Override
    public void endSpan(SpanRef span, Map<String, Object> output) {
        terminalLifecycle.endSpan(span, output);
    }

    @Override
    public void failSpan(SpanRef span, String errorCode, String errorMessage,
                         Throwable errorDetail) {
        if (span == null) {
            return;
        }
        terminalLifecycle.markFailed(span, errorCode, errorMessage, errorDetail);
        String reason = SpanRowFactory.failReason(span, errorCode);
        terminalLifecycle.cancelDescendants(span, reason);
        if (KnowledgeProcessingSpan.KIND_STAGE.equals(span.kind)) {
            stageLifecycle.cascadeDependentStages(span, reason);
            if (IngestSpanTree.isMainPipelineStage(span.name)) {
                attemptLifecycle.finalizeAttempt(span.knowledgeId, span.attempt,
                        KnowledgeProcessingSpan.STATUS_FAILED, null, errorCode, errorMessage);
            }
        }
        heartbeat.touch(span.knowledgeId, span.kind);
    }

    @Override
    public void skipSpan(SpanRef span, String reason) {
        terminalLifecycle.skipSpan(span, reason);
    }

    @Override
    public SpanRef lookupStage(String knowledgeId, int attempt, String stage) {
        return stageLifecycle.lookupStage(knowledgeId, attempt, stage);
    }

    @Override
    public SpanRef lookupSpanByName(String knowledgeId, int attempt, String name) {
        return stageLifecycle.lookupSpanByName(knowledgeId, attempt, name);
    }

    @Override
    public void finalizeAttempt(String knowledgeId, int attempt, String status,
                                Map<String, Object> output, String errorCode,
                                String errorMessage) {
        attemptLifecycle.finalizeAttempt(knowledgeId, attempt, status, output, errorCode, errorMessage);
    }

    @Override
    public void abortAttempt(String knowledgeId, int attempt, String errorCode,
                             String errorMessage, String reason) {
        attemptLifecycle.abortAttempt(knowledgeId, attempt, errorCode, errorMessage, reason);
    }
}
