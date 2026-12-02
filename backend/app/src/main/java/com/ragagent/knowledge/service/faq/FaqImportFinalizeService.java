package com.ragagent.knowledge.service.faq;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.dto.faq.FaqFailedEntry;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * FAQ 导入收尾编排：失败条目 CSV → 计数归一与结果消息 → 结果落库（非 dry）→
 * replace 未引用标签清理 → completed 终态发布一次 → 条件清锁一次。
 *
 * <p>completed 只在收尾协作者全部成功后发布；任一协作者抛异常则由
 * {@link FaqImportExecutionService} 的外层兜底统一落 failed。
 * 清锁失败只记日志，不改写成功终态。</p>
 */
@Component
final class FaqImportFinalizeService {

    private static final Logger log = LoggerFactory.getLogger(FaqImportFinalizeService.class);

    private final FaqImportFailureCsvExporter csvExporter;
    private final FaqImportResultWriter resultWriter;
    private final KnowledgeTagRepository tagRepository;
    private final FaqImportTaskStore taskStore;

    FaqImportFinalizeService(FaqImportFailureCsvExporter csvExporter,
                             FaqImportResultWriter resultWriter,
                             KnowledgeTagRepository tagRepository,
                             FaqImportTaskStore taskStore) {
        this.csvExporter = csvExporter;
        this.resultWriter = resultWriter;
        this.tagRepository = tagRepository;
        this.taskStore = taskStore;
    }

    /**
     * 失败条目 CSV
     * （进度里 failed_entries 清空、failed_entries_url 接管、message 追加 CSV 提示）、
     * 计数归一、结果落库（非 dry）、replace 清理未引用标签、终态 completed。
     */
    void finalizeImport(FaqImportJob job, FaqImportProgress progress, int originalTotalEntries) {
        List<FaqFailedEntry> failedEntries = progress.failedEntries() == null
                ? List.of() : progress.failedEntries();
        String failedEntriesUrl = progress.failedEntriesUrl();
        String message = progress.message();
        if (!failedEntries.isEmpty()) {
            String csvUrl = csvExporter.generateFailedEntriesCsv(job.tenantId(), job.taskId(), failedEntries);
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
        progress = FaqImportProgresses.withMessage(progress, FaqImportResultWriter.buildImportResultMessage(
                job.dryRun() ? "验证完成" : "导入完成", progress));
        progress = FaqImportProgresses.withError(progress, "");

        if (!job.dryRun()) {
            resultWriter.saveImportResultToDatabase(job, progress, originalTotalEntries);
            if ("replace".equals(job.mode())) {
                int deleted = tagRepository.deleteUnusedTags(job.tenantId(),
                        IdCodec.required(job.kbId(), "knowledge_base_id"));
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
        releaseRunningLockQuietly(job);
        log.info("FAQ task completed: {}, dry_run={}, success: {}, added: {}, merged: {}, failed: {}, partial_failed: {}",
                job.taskId(), job.dryRun(), progress.successCount(), progress.addedCount(),
                progress.mergedCount(), progress.failedCount(), progress.partialFailedCount());
    }

    /** 条件清锁的 best-effort 出口：失败只记日志，不改写已发布的 completed 终态。 */
    private void releaseRunningLockQuietly(FaqImportJob job) {
        try {
            taskStore.clearRunningInfoIfMatches(job.kbId(), job.taskId(), job.instanceId(), job.enqueuedAt());
        } catch (RuntimeException e) {
            log.warn("FAQ import task {}: running lock release failed", job.taskId(), e);
        }
    }
}
