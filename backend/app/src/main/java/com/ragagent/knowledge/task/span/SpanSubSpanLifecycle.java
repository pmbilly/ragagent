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

/** subspan/generation 生命周期：超长名截断 + 同名残留 supersede + running 子 span 创建。 */
@Component
class SpanSubSpanLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SpanSubSpanLifecycle.class);

    private final KnowledgeSpanRepository repo;
    private final SpanHeartbeat heartbeat;
    private final SpanStartCache startCache;

    SpanSubSpanLifecycle(KnowledgeSpanRepository repo, SpanHeartbeat heartbeat,
                         SpanStartCache startCache) {
        this.repo = repo;
        this.heartbeat = heartbeat;
        this.startCache = startCache;
    }

    /**
     * fitSpanName（kind 收敛为 subspan/generation）→
     * 先按名 supersede 残留 open 行（任务队列 重试/重启不产生重复条纹）→ 建 running 子 span。
     */
    SpanRef beginSubSpan(SpanRef parent, String name, String kind,
                         Map<String, Object> input) {
        if (parent == null || name == null || name.isEmpty()) {
            return null;
        }
        String fitted = SpanRowFactory.fitSpanName(name);
        String effectiveKind = !KnowledgeProcessingSpan.KIND_GENERATION.equals(kind)
                && !KnowledgeProcessingSpan.KIND_SUB_SPAN.equals(kind)
                ? KnowledgeProcessingSpan.KIND_SUB_SPAN : kind;
        try {
            repo.cancelOpenSpansByName(parent.knowledgeId, parent.attempt, fitted,
                    "TASK_SUPERSEDED", "superseded by a new run of the same subtask");
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] supersede {} before BeginSubSpan failed", fitted, e);
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String id = SpanRowFactory.newSpanId();
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(parent.knowledgeId);
        row.setTenantId(parent.tenantId);
        row.setAttempt(parent.attempt);
        row.setSpanId(id);
        row.setParentSpanId(parent.spanId);
        row.setName(fitted);
        row.setKind(effectiveKind);
        row.setStatus(KnowledgeProcessingSpan.STATUS_RUNNING);
        row.setInput(input);
        row.setStartedAt(now);
        if (!SpanRowFactory.upsertQuiet(repo, row, "BeginSubSpan", parent.spanId, fitted)) {
            return null;
        }
        startCache.record(id, now);
        heartbeat.touch(parent.knowledgeId, effectiveKind);
        SpanRef handle = new SpanRef();
        handle.knowledgeId = parent.knowledgeId;
        handle.tenantId = parent.tenantId;
        handle.attempt = parent.attempt;
        handle.spanId = id;
        handle.parentSpanId = parent.spanId;
        handle.name = fitted;
        handle.kind = effectiveKind;
        handle.status = KnowledgeProcessingSpan.STATUS_RUNNING;
        handle.startedAt = now;
        return handle;
    }
}
