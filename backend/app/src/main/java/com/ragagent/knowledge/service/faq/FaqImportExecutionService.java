package com.ragagent.knowledge.service.faq;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.access.FaqGuard;
import com.ragagent.knowledge.dto.faq.FaqEntryFieldsBatchUpdate;
import com.ragagent.knowledge.dto.faq.FaqEntryFieldsUpdate;
import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import com.ragagent.knowledge.dto.faq.FaqFailedEntry;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.support.FaqImportTaskStore;
import com.ragagent.modelruntime.api.ModelRowView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * FAQ 导入执行面：异步任务体、dry-run 校验编排、成功/失败收口与终态进度。
 *
 * <p>受理与 running 互斥在 {@link FaqImportService}；本类只消费 {@link FaqImportJob}，
 * 依赖方向为「执行 → 校验 / 批次」。</p>
 */
@Service
public class FaqImportExecutionService {

    private static final Logger log = LoggerFactory.getLogger(FaqImportExecutionService.class);

    private final FaqGuard faqGuard;
    private final KnowledgeRepository knowledgeRepository;
    private final FaqImportValidator validator;
    private final FaqImportBatchService batchService;
    private final FaqImportTaskStore taskStore;
    private final FaqIndexWriter faqIndexWriter;
    private final KnowledgeTagRepository tagRepository;

    public FaqImportExecutionService(FaqGuard faqGuard,
                                     KnowledgeRepository knowledgeRepository,
                                     FaqImportValidator validator,
                                     FaqImportBatchService batchService,
                                     FaqImportTaskStore taskStore,
                                     FaqIndexWriter faqIndexWriter,
                                     KnowledgeTagRepository tagRepository) {
        this.faqGuard = faqGuard;
        this.knowledgeRepository = knowledgeRepository;
        this.validator = validator;
        this.batchService = batchService;
        this.taskStore = taskStore;
        this.faqIndexWriter = faqIndexWriter;
        this.tagRepository = tagRepository;
    }

    /**
     * 异步语义：
     * 无 retry/backoff 中间态——任何失败直接落 failed 终态（搜索与移动/复制批同款取舍）。
     * dry_run 只做验证（无 embedding 依赖，确定性）；导入模式在
     */
    public void processImport(FaqImportJob job) {
        TenantContext.set(job.tenantId(), null, null, false, null, false);
        try {
            processImportInner(job);
        } catch (RuntimeException e) {
            // panic → 任务失败（直落终态，无重试）
            log.error("FAQ import task {} crashed", job.taskId(), e);
        }
    }

    private void processImportInner(FaqImportJob job) {
        TenantContext.set(job.tenantId(), null, null, false, null, false);
        try {
            KnowledgeBase kb;
            try {
                kb = faqGuard.validateFAQKnowledgeBase(job.kbId());
            } catch (BizException e) {
                log.warn("FAQ import task {} aborted: KB invalid", job.taskId(), e);
                return;
            }
            Knowledge knowledge = knowledgeRepository.findById(job.knowledgeId());
            if (knowledge == null || knowledge.getTenantId() == null
                    || knowledge.getTenantId() != job.tenantId()
                    || !job.kbId().equals(knowledge.getKnowledgeBaseId())
                    || !"faq".equals(knowledge.getType())) {
                log.warn("FAQ import task {} aborted: document does not belong to its KB", job.taskId());
                return;
            }

            FaqImportProgress progress = new FaqImportProgress(
                    job.taskId(), job.kbId(), job.knowledgeId(), "processing", 0,
                    job.entries().size(), 0, 0, 0, 0, 0,
                    new ArrayList<>(), null, new ArrayList<>(), null, null, 0, 0, null,
                    "正在验证条目...", "", Instant.now().getEpochSecond(),
                    Instant.now().getEpochSecond(), job.dryRun(),
                    null, null, null, 0);
            try {
                validateTagScope(kb, job.entries());
            } catch (BizException e) {
                markImportFailed(job, progress, e.getMessage());
                return;
            }

            int originalTotalEntries = job.entries().size();
            progress = executeFAQDryRunValidation(job, progress);

            if (job.dryRun()) {
                finalizeImport(job, progress, originalTotalEntries);
                return;
            }
            if (progress.validEntryIndices() == null || progress.validEntryIndices().isEmpty()) {
                finalizeImport(job, progress, originalTotalEntries);
                return;
            }

            progress = FaqImportProgresses.withMessage(progress,
                    "验证完成，开始导入 " + progress.validEntryIndices().size() + " 条有效数据...");

            ModelRowView embeddingModel;
            try {
                embeddingModel = faqIndexWriter.requireEmbeddingModel(kb);
            } catch (IllegalStateException e) {
                markImportFailed(job, progress, e.getMessage());
                return;
            }
            try {
                FaqImportProgress done = batchService.executeImportBatches(
                        job, kb, knowledge, embeddingModel, progress);
                finalizeImport(job, done, originalTotalEntries);
            } catch (FaqImportBatchFailure e) {
                markImportFailed(job, e.progress(), e.getMessage());
            }
        } finally {
            TenantContext.clear();
        }
    }

    /**
     * * append 走四阶段校验（含合并候选与后校验）、replace 走三阶段校验。
     * 进度对象不可变（record）——返回更新后的实例并落库。
     */
    private FaqImportProgress executeFAQDryRunValidation(FaqImportJob job, FaqImportProgress progress) {
        List<Integer> valid = "append".equals(job.mode())
                ? validator.validateAppendMode(job.tenantId(), job.kbId(), job.entries(), progress)
                : validator.validateReplaceMode(job.entries(), progress);
        // 校验内部的 withValidationResults 是不可变 record 的局部副本——
        // 以存储里的最新进度为基底重建（无进程内共享可变状态）
        progress = FaqImportProgresses.withValidEntryIndices(taskStore.getProgress(job.taskId()), valid);
        taskStore.saveProgress(progress);
        return progress;
    }

    /**
     * 失败条目 CSV
     * （进度里 failed_entries 清空、failed_entries_url 接管、message 追加 CSV 提示）、
     * 计数归一、结果落库（非 dry）、replace 清理未引用标签、终态 completed。
     */
    private void finalizeImport(FaqImportJob job, FaqImportProgress progress, int originalTotalEntries) {
        List<FaqFailedEntry> failedEntries = progress.failedEntries() == null
                ? List.of() : progress.failedEntries();
        String failedEntriesUrl = progress.failedEntriesUrl();
        String message = progress.message();
        if (!failedEntries.isEmpty()) {
            String csvUrl = batchService.generateFailedEntriesCsv(job.tenantId(), job.taskId(), failedEntries);
            if (csvUrl != null && !csvUrl.isEmpty()) {
                failedEntriesUrl = csvUrl;
                message = message + " (失败记录已导出为CSV)";
            }
        }
        progress = FaqImportProgresses.withValidationResults(progress,
                failedEntriesUrl == null || failedEntriesUrl.isEmpty() ? failedEntries : List.of(),
                progress.failedCount(), progress.partialFailedCount(), null, failedEntriesUrl);
        progress = FaqImportProgresses.withMessage(progress, message);

        progress = FaqImportProgresses.withStatus(progress, "completed", 100, originalTotalEntries);
        int successCount;
        if (progress.validEntryIndices() != null && !progress.validEntryIndices().isEmpty()) {
            successCount = progress.validEntryIndices().size() - progress.partialFailedCount();
        } else if (progress.successEntries() != null && !progress.successEntries().isEmpty()) {
            successCount = progress.successEntries().size() - progress.partialFailedCount();
        } else {
            successCount = originalTotalEntries - progress.failedCount() - progress.partialFailedCount();
        }
        if (successCount < 0) {
            successCount = 0;
        }
        int skippedCount = originalTotalEntries - successCount - progress.partialFailedCount() - progress.failedCount();
        if (skippedCount < 0) {
            skippedCount = 0;
        }
        int addedCount = progress.addedCount();
        if (addedCount == 0 && progress.mergedCount() > 0) {
            addedCount = Math.max(successCount - progress.mergedCount(), 0);
        } else if (addedCount == 0) {
            addedCount = successCount;
        }
        progress = FaqImportProgresses.withCounts(progress, successCount, skippedCount, addedCount);
        progress = FaqImportProgresses.withMessage(progress, FaqImportBatchService.buildImportResultMessage(
                job.dryRun() ? "验证完成" : "导入完成", progress));
        progress = FaqImportProgresses.withError(progress, "");
        taskStore.saveProgress(progress);

        if (!job.dryRun()) {
            batchService.saveImportResultToDatabase(job, progress, originalTotalEntries);
            if ("replace".equals(job.mode())) {
                int deleted = tagRepository.deleteUnusedTags(job.tenantId(), job.kbId());
                if (deleted > 0) {
                    log.info("FAQ import task {}: cleaned up {} unused tags after replace import",
                            job.taskId(), deleted);
                }
            }
        }
        // updateFAQImportProgressStatus(completed)：终态覆写 + 清 running key
        progress = FaqImportProgresses.withStatus(progress, "completed", 100, originalTotalEntries);
        progress = FaqImportProgresses.withUpdatedNow(progress);
        progress = FaqImportProgresses.withError(progress, "");
        taskStore.saveProgress(progress);
        taskStore.clearRunningInfoIfMatches(job.kbId(), job.taskId(), job.instanceId(), job.enqueuedAt());
        log.info("FAQ task completed: {}, dry_run={}, success: {}, added: {}, merged: {}, failed: {}, partial_failed: {}",
                job.taskId(), job.dryRun(), progress.successCount(), progress.addedCount(),
                progress.mergedCount(), progress.failedCount(), progress.partialFailedCount());
    }

    private void markImportFailed(FaqImportJob job, FaqImportProgress progress, String error) {
        progress = FaqImportProgresses.withStatus(progress, "failed", 0, progress.total());
        progress = FaqImportProgresses.withMessage(progress, "导入失败");
        progress = FaqImportProgresses.withError(progress, error);
        progress = FaqImportProgresses.withUpdatedNow(progress);
        taskStore.saveProgress(progress);
        taskStore.clearRunningInfoIfMatches(job.kbId(), job.taskId(), job.instanceId(), job.enqueuedAt());
        log.warn("FAQ import task {} failed: {}", job.taskId(), error);
    }

    /** 标签 scope 校验：受理与执行两侧共用同一实现。 */
    void validateTagScope(KnowledgeBase kb, List<FaqEntryPayload> entries) {
        Map<Long, FaqEntryFieldsUpdate> byTag = new LinkedHashMap<>();
        for (FaqEntryPayload entry : entries) {
            if (entry.tagId() != 0) {
                byTag.putIfAbsent(entry.tagId(), new FaqEntryFieldsUpdate(null, null, null));
            }
        }
        faqGuard.planFAQFields(kb, new FaqEntryFieldsBatchUpdate(null, byTag, null));
    }
}
