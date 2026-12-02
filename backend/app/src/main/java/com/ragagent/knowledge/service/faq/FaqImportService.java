package com.ragagent.knowledge.service.faq;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.api.faq.FaqChunkMetadataCodec;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.access.FaqGuard;
import com.ragagent.knowledge.dto.faq.FaqBatchUpsertPayload;
import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.dto.faq.FaqImportResult;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.dispatch.KnowledgeTaskIdCodec;
import com.ragagent.knowledge.service.dispatch.KnowledgeTaskRunner;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * FAQ 条目批量导入受理面：入口校验、running 互斥、taskId 与进度初始化；
 * 异步执行、校验与批次写入分别委任 {@link FaqImportExecutionService} /
 * {@link FaqImportValidator} / {@link FaqImportBatchService}。
 *
 * <p>执行模型：受理即返回 taskId，导入在虚拟线程内异步推进，进度经
 * {@link FaqImportTaskStore} 查询；失败即终态（不重试）。dry-run 只校验不落库。</p>
 */
@Service
public class FaqImportService {

    private static final Logger log = LoggerFactory.getLogger(FaqImportService.class);

    private final KnowledgeTaskRunner taskExecutor;
    private final FaqImportExecutionService executionService;
    private final FaqImportTaskStore taskStore;
    private final FaqGuard faqGuard;
    private final FaqIndexWriter faqIndexWriter;
    private final KnowledgeRepository knowledgeRepository;

    public FaqImportService(KnowledgeTaskRunner taskExecutor,
                            FaqImportExecutionService executionService,
                            FaqImportTaskStore taskStore,
                            FaqGuard faqGuard,
                            FaqIndexWriter faqIndexWriter,
                            KnowledgeRepository knowledgeRepository) {
        this.taskExecutor = taskExecutor;
        this.executionService = executionService;
        this.taskStore = taskStore;
        this.faqGuard = faqGuard;
        this.faqIndexWriter = faqIndexWriter;
        this.knowledgeRepository = knowledgeRepository;
    }

    private static long tenantId() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0 : tid;
    }

    // ── 导入（Upsert）与进度 ──

    /**
     * binding 校验
     * （entries required / mode oneof）在 controller；这里的判定顺序：
     * 空条目 → writable → tag scope → task_id 合法性 → running 锁 → 容器 →
     * 进度初始化 → 入队。
     */
    public String upsertEntries(String kbId, FaqBatchUpsertPayload payload) {
        if (payload == null || payload.entries() == null || payload.entries().isEmpty()) {
            throw BizException.of(KnowledgeCode.FAQ_IMPORT_EMPTY, 400);
        }
        final String mode = payload.mode() == null || payload.mode().isEmpty()
                ? "append" : payload.mode();
        if (!"append".equals(mode) && !"replace".equals(mode)) {
            throw BizException.of(KnowledgeCode.FAQ_IMPORT_MODE_INVALID, 400);
        }

        long kbIdValue = IdCodec.required(kbId, "knowledge_base_id");
        KnowledgeBase kb = faqGuard.writableFAQKnowledgeBase(kbIdValue);
        executionService.validateTagScope(kb, payload.entries());
        long tid = tenantId();

        String taskId = payload.taskId() == null ? "" : payload.taskId().trim();
        final String effectiveTaskId;
        if (taskId.isEmpty()) {
            effectiveTaskId = KnowledgeTaskIdCodec.generateTaskId("faq_import", tid, kbId);
        } else if (!validateTaskId(taskId)) {
            throw BizException.of(KnowledgeCode.FAQ_IMPORT_TASK_ID_INVALID, 400);
        } else {
            effectiveTaskId = taskId;
        }

        String runningTaskId = taskStore.getRunningTaskId(kbId);
        if (runningTaskId != null && !runningTaskId.isEmpty()) {
            throw BizException.of(KnowledgeCode.FAQ_IMPORT_RUNNING, 400, runningTaskId);
        }

        Knowledge faqKnowledge = faqIndexWriter.ensureFAQKnowledge(tid, kb);
        if (faqKnowledge == null) {
            throw new IllegalStateException("failed to ensure FAQ knowledge: knowledge not found");
        }

        long enqueuedAt = Instant.now().getEpochSecond();
        String instanceId = UUID.randomUUID().toString();
        taskStore.setRunningInfo(kbId, new FaqImportTaskStore.RunningInfo(effectiveTaskId, enqueuedAt, instanceId));

        FaqImportProgress progress = new FaqImportProgress(
                effectiveTaskId, kbId, IdCodec.format(faqKnowledge.getId()), "pending", 0,
                payload.entries().size(), 0, 0, 0, 0, 0,
                new ArrayList<>(), null, null, null, null, 0, 0, null,
                "任务已创建，等待处理", "", Instant.now().getEpochSecond(),
                Instant.now().getEpochSecond(), payload.dryRun(),
                null, null, null, 0);
        taskStore.saveProgress(progress);

        log.info("FAQ import task initialized: {}, kb={}, total={}, dry_run={}",
                effectiveTaskId, kbId, payload.entries().size(), payload.dryRun());

        // 受理后在虚拟线程内执行；entries 复制成可变列表（校验阶段会就地改写）
        List<FaqEntryPayload> entries = new ArrayList<>(payload.entries());
        FaqImportJob job = new FaqImportJob(tid, effectiveTaskId, kbId,
                IdCodec.format(faqKnowledge.getId()),
                mode, payload.dryRun(), enqueuedAt, instanceId, entries);
        taskExecutor.submit("faq-import", () -> executionService.processImport(job));

        if (!payload.dryRun()) {
            log.info("FAQ import started: task={}, kb={}, mode={}, total={}",
                    effectiveTaskId, kbId, mode, entries.size());
        }
        return effectiveTaskId;
    }

    /** completed 时用
     *  knowledges.last_faq_import_result 覆盖统计字段。 */
    public FaqImportProgress getImportProgress(String taskId) {
        FaqImportProgress progress = taskStore.getProgress(taskId);
        if (progress == null) {
            throw BizException.of(KnowledgeCode.FAQ_IMPORT_TASK_NOT_FOUND, 404);
        }
        if ("completed".equals(progress.status()) && progress.knowledgeId() != null
                && !progress.knowledgeId().isEmpty()) {
            Knowledge knowledge = knowledgeRepository.findById(
                    IdCodec.required(progress.knowledgeId(), "knowledge_id"));
            if (knowledge != null) {
                FaqImportResult result = parseImportResult(knowledge.getLastFaqImportResult());
                if (result != null) {
                    progress = new FaqImportProgress(
                            progress.taskId(), progress.kbId(), progress.knowledgeId(),
                            progress.status(), progress.progress(), progress.total(),
                            progress.processed(),
                            result.successCount(), result.failedCount(),
                            result.partialFailedCount(), result.skippedCount(),
                            progress.failedEntries(),
                            result.failedEntriesUrl() == null || result.failedEntriesUrl().isEmpty()
                                    ? progress.failedEntriesUrl() : result.failedEntriesUrl(),
                            progress.successEntries(),
                            progress.validEntryIndices(), progress.mergeEntryIndices(),
                            result.mergedCount(), result.addedCount(), progress.mergeDetails(),
                            progress.message(), progress.error(),
                            progress.createdAt(), progress.updatedAt(), progress.dryRun(),
                            result.importMode(), result.importedAt(),
                            result.displayStatus(), result.processingTime());
                }
            }
        }
        return progress;
    }

    public void updateLastImportResultDisplayStatus(String kbId, String displayStatus) {
        if (!"open".equals(displayStatus) && !"close".equals(displayStatus)) {
            throw BizException.of(KnowledgeCode.FAQ_DISPLAY_STATUS_INVALID, 400);
        }
        long kbIdValue = IdCodec.required(kbId, "knowledge_base_id");
        KnowledgeBase kb = faqGuard.writableFAQKnowledgeBase(kbIdValue);
        long tid = kb.getTenantId() == null ? tenantId() : kb.getTenantId();

        List<Knowledge> knowledgeList = knowledgeRepository.listByTenantAndKb(tid, kbIdValue);
        Knowledge faqKnowledge = null;
        for (Knowledge k : knowledgeList) {
            if ("faq".equals(k.getType())) {
                faqKnowledge = k;
                break;
            }
        }
        if (faqKnowledge == null) {
            throw BizException.of(KnowledgeCode.FAQ_KNOWLEDGE_MISSING, 404);
        }
        FaqImportResult result = parseImportResult(faqKnowledge.getLastFaqImportResult());
        if (result == null) {
            throw BizException.of(KnowledgeCode.FAQ_IMPORT_RESULT_MISSING, 404);
        }
        FaqImportResult updated = new FaqImportResult(result.totalEntries(), result.successCount(),
                result.failedCount(), result.partialFailedCount(), result.skippedCount(),
                result.mergedCount(), result.addedCount(), result.importMode(), result.importedAt(),
                result.taskId(), result.failedEntriesUrl(), displayStatus, result.processingTime());
        faqKnowledge.setLastFaqImportResult(FaqChunkMetadataCodec.JSON.valueToTree(updated));
        knowledgeRepository.updateById(faqKnowledge);
    }

    /** ：≤128 且仅 [A-Za-z0-9_-]。 */
    private static boolean validateTaskId(String taskId) {
        if (taskId == null || taskId.isEmpty() || taskId.length() > 128) {
            return false;
        }
        for (int i = 0; i < taskId.length(); i++) {
            char c = taskId.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private FaqImportResult parseImportResult(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode() || node.isEmpty()) {
            return null;
        }
        try {
            return FaqChunkMetadataCodec.JSON.treeToValue(node, FaqImportResult.class);
        } catch (JacksonException e) {
            return null;
        }
    }
}
