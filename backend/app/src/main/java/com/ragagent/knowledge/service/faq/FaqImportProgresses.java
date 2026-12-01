package com.ragagent.knowledge.service.faq;

import com.ragagent.knowledge.dto.faq.FaqFailedEntry;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.dto.faq.FaqSuccessEntry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * FAQ 导入进度的不可变更新助手：{@link FaqImportProgress} 是 record，
 * 每次覆写都返回新实例，由调用方决定落库时机。
 */
final class FaqImportProgresses {

    private FaqImportProgresses() {}

    static FaqImportProgress withMessage(FaqImportProgress p, String message) {
        return new FaqImportProgress(p.taskId(), p.kbId(), p.knowledgeId(), p.status(), p.progress(),
                p.total(), p.processed(), p.successCount(), p.failedCount(), p.partialFailedCount(),
                p.skippedCount(), p.failedEntries(), p.failedEntriesUrl(), p.successEntries(),
                p.validEntryIndices(), p.mergeEntryIndices(), p.mergedCount(), p.addedCount(),
                p.mergeDetails(), message, p.error(), p.createdAt(), p.updatedAt(), p.dryRun(),
                p.importMode(), p.importedAt(), p.displayStatus(), p.processingTime());
    }

    static FaqImportProgress withError(FaqImportProgress p, String error) {
        return new FaqImportProgress(p.taskId(), p.kbId(), p.knowledgeId(), p.status(), p.progress(),
                p.total(), p.processed(), p.successCount(), p.failedCount(), p.partialFailedCount(),
                p.skippedCount(), p.failedEntries(), p.failedEntriesUrl(), p.successEntries(),
                p.validEntryIndices(), p.mergeEntryIndices(), p.mergedCount(), p.addedCount(),
                p.mergeDetails(), p.message(), error, p.createdAt(), p.updatedAt(), p.dryRun(),
                p.importMode(), p.importedAt(), p.displayStatus(), p.processingTime());
    }

    static FaqImportProgress withStatus(FaqImportProgress p, String status, int prog, int processed) {
        return new FaqImportProgress(p.taskId(), p.kbId(), p.knowledgeId(), status, prog,
                p.total(), processed, p.successCount(), p.failedCount(), p.partialFailedCount(),
                p.skippedCount(), p.failedEntries(), p.failedEntriesUrl(), p.successEntries(),
                p.validEntryIndices(), p.mergeEntryIndices(), p.mergedCount(), p.addedCount(),
                p.mergeDetails(), p.message(), p.error(), p.createdAt(), p.updatedAt(), p.dryRun(),
                p.importMode(), p.importedAt(), p.displayStatus(), p.processingTime());
    }

    /** 批次成功后累积 success_entries。 */
    static FaqImportProgress withSuccessEntries(FaqImportProgress p,
                                                List<FaqSuccessEntry> successEntries) {
        return new FaqImportProgress(p.taskId(), p.kbId(), p.knowledgeId(), p.status(), p.progress(),
                p.total(), p.processed(), p.successCount(), p.failedCount(), p.partialFailedCount(),
                p.skippedCount(), p.failedEntries(), p.failedEntriesUrl(),
                successEntries == null ? List.of() : new ArrayList<>(successEntries),
                p.validEntryIndices(), p.mergeEntryIndices(), p.mergedCount(), p.addedCount(),
                p.mergeDetails(), p.message(), p.error(), p.createdAt(), p.updatedAt(), p.dryRun(),
                p.importMode(), p.importedAt(), p.displayStatus(), p.processingTime());
    }

    static FaqImportProgress withUpdatedNow(FaqImportProgress p) {
        return new FaqImportProgress(p.taskId(), p.kbId(), p.knowledgeId(), p.status(), p.progress(),
                p.total(), p.processed(), p.successCount(), p.failedCount(), p.partialFailedCount(),
                p.skippedCount(), p.failedEntries(), p.failedEntriesUrl(), p.successEntries(),
                p.validEntryIndices(), p.mergeEntryIndices(), p.mergedCount(), p.addedCount(),
                p.mergeDetails(), p.message(), p.error(), p.createdAt(),
                Instant.now().getEpochSecond(), p.dryRun(),
                p.importMode(), p.importedAt(), p.displayStatus(), p.processingTime());
    }

    static FaqImportProgress withCounts(FaqImportProgress p, int successCount, int skippedCount,
                                        int addedCount) {
        return new FaqImportProgress(p.taskId(), p.kbId(), p.knowledgeId(), p.status(), p.progress(),
                p.total(), p.processed(), successCount, p.failedCount(), p.partialFailedCount(),
                skippedCount, p.failedEntries(), p.failedEntriesUrl(), p.successEntries(),
                p.validEntryIndices(), p.mergeEntryIndices(), p.mergedCount(), addedCount,
                p.mergeDetails(), p.message(), p.error(), p.createdAt(), p.updatedAt(), p.dryRun(),
                p.importMode(), p.importedAt(), p.displayStatus(), p.processingTime());
    }

    static FaqImportProgress withValidEntryIndices(FaqImportProgress p, List<Integer> valid) {
        return new FaqImportProgress(p.taskId(), p.kbId(), p.knowledgeId(), p.status(), p.progress(),
                p.total(), p.processed(), p.successCount(), p.failedCount(), p.partialFailedCount(),
                p.skippedCount(), p.failedEntries(), p.failedEntriesUrl(), p.successEntries(),
                valid, p.mergeEntryIndices(), p.mergedCount(), p.addedCount(),
                p.mergeDetails(), p.message(), p.error(), p.createdAt(), p.updatedAt(), p.dryRun(),
                p.importMode(), p.importedAt(), p.displayStatus(), p.processingTime());
    }

    /** 校验结果落进度（failedEntries/failedCount/partialFailedCount/mergeIndices/failedUrl 的部分覆写）。 */
    static FaqImportProgress withValidationResults(FaqImportProgress p,
                                                   List<FaqFailedEntry> failedEntries,
                                                   Integer failedCount,
                                                   Integer partialFailedCount,
                                                   List<Integer> mergeEntryIndices,
                                                   String failedEntriesUrl) {
        return new FaqImportProgress(p.taskId(), p.kbId(), p.knowledgeId(), p.status(), p.progress(),
                p.total(), p.processed(),
                p.successCount(),
                failedCount == null ? p.failedCount() : failedCount,
                partialFailedCount == null ? p.partialFailedCount() : partialFailedCount,
                p.skippedCount(),
                failedEntries == null ? p.failedEntries() : failedEntries,
                failedEntriesUrl == null ? p.failedEntriesUrl() : failedEntriesUrl,
                p.successEntries(),
                p.validEntryIndices(),
                mergeEntryIndices == null ? p.mergeEntryIndices() : mergeEntryIndices,
                p.mergedCount(), p.addedCount(),
                p.mergeDetails(), p.message(), p.error(), p.createdAt(), p.updatedAt(), p.dryRun(),
                p.importMode(), p.importedAt(), p.displayStatus(), p.processingTime());
    }
}
