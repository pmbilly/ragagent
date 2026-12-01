package com.ragagent.knowledge.task.span;

import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.SpanRef;
import com.ragagent.knowledge.repository.KnowledgeSpanRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** stage 生命周期：begin（含同名重入/rootless）、stage/name 查找与依赖阶段级联。 */
@Component
class SpanStageLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SpanStageLifecycle.class);

    private final KnowledgeSpanRepository repo;
    private final SpanHeartbeat heartbeat;
    private final SpanStartCache startCache;

    SpanStageLifecycle(KnowledgeSpanRepository repo, SpanHeartbeat heartbeat,
                       SpanStartCache startCache) {
        this.repo = repo;
        this.heartbeat = heartbeat;
        this.startCache = startCache;
    }

    /**
     * 找 root 作父 + 检测同名 stage 行（重入必须复用
     * 原 span_id，重置为 running 并清终态字段）；无 root 时记录 rootless stage。
     */
    SpanRef beginStage(String knowledgeId, int attempt, String stage,
                       Map<String, Object> input) {
        if (knowledgeId == null || knowledgeId.isEmpty() || stage == null || stage.isEmpty()) {
            return null;
        }
        List<KnowledgeProcessingSpan> rows;
        try {
            rows = repo.listByAttempt(knowledgeId, attempt);
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] BeginStage list failed kid={} attempt={}", knowledgeId, attempt, e);
            return null;
        }
        String rootId = "";
        long tenantId = 0;
        KnowledgeProcessingSpan existing = null;
        for (KnowledgeProcessingSpan r : rows) {
            if (KnowledgeProcessingSpan.KIND_ROOT.equals(r.getKind()) && rootId.isEmpty()) {
                rootId = r.getSpanId();
                tenantId = r.getTenantId();
            }
            if (KnowledgeProcessingSpan.KIND_STAGE.equals(r.getKind())
                    && stage.equals(r.getName())) {
                existing = r;
            }
        }
        if (rootId.isEmpty()) {
            log.warn("[SpanRecorder] BeginStage: no root for kid={} attempt={}, recording rootless",
                    knowledgeId, attempt);
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (existing != null) {
            return reenterStage(existing, tenantId, input, now);
        }
        return openStage(knowledgeId, attempt, stage, rootId, tenantId, input, now);
    }

    /** 重入：保留 span_id（已引用的子 span 不脱钩）→ 重置 running + 清终态字段。 */
    private SpanRef reenterStage(KnowledgeProcessingSpan existing, long fallbackTenantId,
                                 Map<String, Object> input, OffsetDateTime now) {
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(existing.getKnowledgeId());
        row.setTenantId(existing.getTenantId() > 0 ? existing.getTenantId() : fallbackTenantId);
        row.setAttempt(existing.getAttempt());
        row.setSpanId(existing.getSpanId());
        row.setParentSpanId(existing.getParentSpanId());
        row.setName(existing.getName());
        row.setKind(existing.getKind());
        row.setStatus(KnowledgeProcessingSpan.STATUS_RUNNING);
        row.setInput(input);
        row.setStartedAt(now);
        if (!SpanRowFactory.upsertQuiet(repo, row, "BeginStage re-enter",
                existing.getKnowledgeId(), existing.getName())) {
            return null;
        }
        startCache.record(existing.getSpanId(), now);
        heartbeat.touch(existing.getKnowledgeId(), KnowledgeProcessingSpan.KIND_STAGE);
        SpanRef handle = new SpanRef();
        handle.knowledgeId = existing.getKnowledgeId();
        handle.tenantId = row.getTenantId();
        handle.attempt = existing.getAttempt();
        handle.spanId = existing.getSpanId();
        handle.parentSpanId = existing.getParentSpanId();
        handle.name = existing.getName();
        handle.kind = existing.getKind();
        handle.status = KnowledgeProcessingSpan.STATUS_RUNNING;
        handle.startedAt = now;
        return handle;
    }

    private SpanRef openStage(String knowledgeId, int attempt, String stage,
                              String rootId, long tenantId, Map<String, Object> input,
                              OffsetDateTime now) {
        String id = SpanRowFactory.newSpanId();
        KnowledgeProcessingSpan row = new KnowledgeProcessingSpan();
        row.setKnowledgeId(knowledgeId);
        row.setTenantId(tenantId);
        row.setAttempt(attempt);
        row.setSpanId(id);
        row.setParentSpanId(rootId);
        row.setName(stage);
        row.setKind(KnowledgeProcessingSpan.KIND_STAGE);
        row.setStatus(KnowledgeProcessingSpan.STATUS_RUNNING);
        row.setInput(input);
        row.setStartedAt(now);
        if (!SpanRowFactory.upsertQuiet(repo, row, "BeginStage", knowledgeId, stage)) {
            return null;
        }
        startCache.record(id, now);
        heartbeat.touch(knowledgeId, KnowledgeProcessingSpan.KIND_STAGE);
        SpanRef handle = new SpanRef();
        handle.knowledgeId = knowledgeId;
        handle.tenantId = tenantId;
        handle.attempt = attempt;
        handle.spanId = id;
        handle.parentSpanId = rootId;
        handle.name = stage;
        handle.kind = KnowledgeProcessingSpan.KIND_STAGE;
        handle.status = KnowledgeProcessingSpan.STATUS_RUNNING;
        handle.startedAt = now;
        return handle;
    }

    /** 首个同名 stage 行 → handle。 */
    SpanRef lookupStage(String knowledgeId, int attempt, String stage) {
        List<KnowledgeProcessingSpan> rows;
        try {
            rows = repo.listByAttempt(knowledgeId, attempt);
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] LookupStage list failed kid={} attempt={}", knowledgeId, attempt, e);
            return null;
        }
        for (KnowledgeProcessingSpan r : rows) {
            if (!KnowledgeProcessingSpan.KIND_STAGE.equals(r.getKind())
                    || !stage.equals(r.getName())) {
                continue;
            }
            return SpanRowFactory.toHandle(r);
        }
        return null;
    }

    /** 首个同名行（任意 kind）→ handle；空参守卫。 */
    SpanRef lookupSpanByName(String knowledgeId, int attempt, String name) {
        if (name == null || name.isEmpty() || knowledgeId == null || knowledgeId.isEmpty()
                || attempt <= 0) {
            return null;
        }
        String fitted = SpanRowFactory.fitSpanName(name);
        List<KnowledgeProcessingSpan> rows;
        try {
            rows = repo.listByAttempt(knowledgeId, attempt);
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] LookupSpanByName list failed kid={} attempt={}", knowledgeId, attempt, e);
            return null;
        }
        for (KnowledgeProcessingSpan r : rows) {
            if (!fitted.equals(r.getName())) {
                continue;
            }
            return SpanRowFactory.toHandle(r);
        }
        return null;
    }

    /**
     * 把依赖闭包内的 pending/running
     * STAGE 行翻 cancelled（UPSTREAM_FAILED + reason），并对其子树再走
     * CancelDescendants（清掉已挂上的 in-flight 子 span）。
     */
    void cascadeDependentStages(SpanRef failedStage, String reason) {
        List<KnowledgeProcessingSpan> rows;
        try {
            rows = repo.listByAttempt(failedStage.knowledgeId, failedStage.attempt);
        } catch (RuntimeException e) {
            return;
        }
        List<String> dependents = IngestSpanTree.stagesDependingOn(failedStage.name);
        if (dependents.isEmpty()) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        for (KnowledgeProcessingSpan row : rows) {
            if (!KnowledgeProcessingSpan.KIND_STAGE.equals(row.getKind())) {
                continue;
            }
            if (!KnowledgeProcessingSpan.STATUS_PENDING.equals(row.getStatus())
                    && !KnowledgeProcessingSpan.STATUS_RUNNING.equals(row.getStatus())) {
                continue;
            }
            if (!dependents.contains(row.getName())) {
                continue;
            }
            KnowledgeProcessingSpan updated = row.copy();
            updated.setStatus(KnowledgeProcessingSpan.STATUS_CANCELLED);
            updated.setErrorCode("UPSTREAM_FAILED");
            updated.setErrorMessage(reason);
            updated.setFinishedAt(now);
            if (!SpanRowFactory.upsertQuiet(repo, updated, "cascade dependent stage",
                    row.getName(), null)) {
                continue;
            }
            try {
                repo.cancelDescendants(row.getKnowledgeId(), row.getAttempt(), row.getSpanId(), reason);
            } catch (RuntimeException e) {
                log.warn("[SpanRecorder] cascade descendants of dependent {}", row.getName(), e);
            }
        }
    }
}
