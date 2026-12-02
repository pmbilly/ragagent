package com.ragagent.knowledge.service.query;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.chunk.KnowledgeSpanPort;
import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.domain.span.SpanRef;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * {@link KnowledgeSpanPort} 的 knowledge 侧实现。
 *
 * <p>逻辑整体搬自 wiki 侧的 {@code WikiBatchExecutor.WikiSpans}（含
 * {@code latestAttempt → lookupStage(postprocess) → beginSubSpan} 的三步与 best-effort 语义），
 * 只是把 {@link SpanRef} 收成不透明包装。</p>
 */
@Component
public class KnowledgeSpanAdapter implements KnowledgeSpanPort {

    private final ObjectProvider<SpanRecorder> trackerProvider;

    public KnowledgeSpanAdapter(ObjectProvider<SpanRecorder> trackerProvider) {
        this.trackerProvider = trackerProvider;
    }

    @Override
    public KnowledgeSpanPort.SpanHandle beginWikiSubspan(String knowledgeId, Map<String, Object> input) {
        SpanRecorder tracker = tracker();
        if (tracker == null || knowledgeId == null || knowledgeId.isEmpty()) {
            return null;
        }
        try {
            long kid = IdCodec.required(knowledgeId, "knowledge_id");
            int attempt = tracker.latestAttempt(kid);
            if (attempt <= 0) {
                return null;
            }
            SpanRef parent = tracker.lookupStage(kid, attempt,
                    KnowledgeProcessingSpan.STAGE_POST_PROCESS);
            if (parent == null) {
                return null;
            }
            return wrap(tracker.beginSubSpan(parent, "postprocess.wiki",
                    KnowledgeProcessingSpan.KIND_SUB_SPAN, input));
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public KnowledgeSpanPort.SpanHandle beginSubSpan(KnowledgeSpanPort.SpanHandle parent,
            String name, Map<String, Object> input) {
        SpanRecorder tracker = tracker();
        SpanRef parentRef = unwrap(parent);
        if (tracker == null || parentRef == null || name == null || name.isEmpty()) {
            return null;
        }
        try {
            return wrap(tracker.beginSubSpan(parentRef, name,
                    KnowledgeProcessingSpan.KIND_SUB_SPAN, input));
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public void endSpan(KnowledgeSpanPort.SpanHandle span, Map<String, Object> output) {
        SpanRecorder tracker = tracker();
        SpanRef ref = unwrap(span);
        if (tracker == null || ref == null) {
            return;
        }
        try {
            tracker.endSpan(ref, output);
        } catch (RuntimeException e) {
            // best-effort：追踪失败不阻断批次
        }
    }

    @Override
    public void failSpan(KnowledgeSpanPort.SpanHandle span, String errorCode, String errorMessage,
            Throwable error) {
        SpanRecorder tracker = tracker();
        SpanRef ref = unwrap(span);
        if (tracker == null || ref == null) {
            return;
        }
        try {
            tracker.failSpan(ref, errorCode, errorMessage, error);
        } catch (RuntimeException e) {
            // best-effort
        }
    }

    @Override
    public void skipSpan(KnowledgeSpanPort.SpanHandle span, String reason) {
        SpanRecorder tracker = tracker();
        SpanRef ref = unwrap(span);
        if (tracker == null || ref == null) {
            return;
        }
        try {
            tracker.skipSpan(ref, reason);
        } catch (RuntimeException e) {
            // best-effort
        }
    }

    private SpanRecorder tracker() {
        return trackerProvider == null ? null : trackerProvider.getIfAvailable();
    }

    private static KnowledgeSpanPort.SpanHandle wrap(SpanRef ref) {
        return ref == null ? null : new Handle(ref);
    }

    private static SpanRef unwrap(KnowledgeSpanPort.SpanHandle span) {
        return span instanceof Handle h ? h.delegate : null;
    }

    /** 不透明句柄：只在本类内与 {@link SpanRef} 互相转换。 */
    private static final class Handle implements KnowledgeSpanPort.SpanHandle {

        private final SpanRef delegate;

        Handle(SpanRef delegate) {
            this.delegate = delegate;
        }
    }
}
