package com.ragagent.knowledge.service.faq;

import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import com.ragagent.knowledge.dto.faq.FaqFailedEntry;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.support.FaqImportTaskStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * FAQ 导入校验面的**编排与进度更新**：append 走五遍（标准问遍 → 批内问题 →
 * 相似问 → 反例 → 合并后校验），replace 走三遍（标准问遍 → 相似问 → 反例）。
 *
 * <p>既有库索引在 {@link FaqImportExistingIndex}；共同冲突规则（批内去重、反例、
 * 失败条目工厂）在 {@link FaqImportConflictValidator}；append 特有的 merge 候选与
 * 后校验在 {@link FaqImportMergeValidator}。</p>
 */
@Component
final class FaqImportValidator {

    private static final Logger log = LoggerFactory.getLogger(FaqImportValidator.class);

    private final FaqImportExistingIndex existingIndex;
    private final FaqImportConflictValidator conflictValidator;
    private final FaqImportMergeValidator mergeValidator;
    private final FaqImportTaskStore taskStore;

    FaqImportValidator(FaqImportExistingIndex existingIndex,
                       FaqImportConflictValidator conflictValidator,
                       FaqImportMergeValidator mergeValidator,
                       FaqImportTaskStore taskStore) {
        this.existingIndex = existingIndex;
        this.conflictValidator = conflictValidator;
        this.mergeValidator = mergeValidator;
        this.taskStore = taskStore;
    }

    List<Integer> validateAppendMode(long tenantId, String kbId,
                                     List<FaqEntryPayload> entries,
                                     FaqImportProgress progress) {
        FaqImportExistingIndex.Index index = existingIndex.load(kbId);
        FaqImportMergeValidator.StdQPass pass =
                mergeValidator.validateStandardQuestions(entries, progress, index);
        List<Integer> validIndices = new ArrayList<>(pass.validIndices());
        Map<Integer, Chunk> mergeChunkMap = pass.mergeChunkMap();
        List<FaqFailedEntry> failedEntries = pass.failedEntries();
        int failedCount = pass.failedCount();

        Map<String, Integer> batchAllQuestions =
                conflictValidator.collectBatchQuestions(entries, validIndices);
        Map<Integer, List<String>> removedSimilarMap = mergeValidator.filterSimilarQuestions(
                entries, validIndices, index, mergeChunkMap, batchAllQuestions);
        Map<Integer, List<String>> removedNegativeMap =
                conflictValidator.filterNegativeQuestions(entries, validIndices);

        FaqImportMergeValidator.PostValidation post = mergeValidator.postValidateMerges(
                entries, validIndices, mergeChunkMap, failedEntries);
        failedCount += post.failedCount();
        int mergeCount = post.mergeCount();

        int partialFailedCount = conflictValidator.accumulatePartialFailures(entries, validIndices,
                removedSimilarMap, removedNegativeMap, failedEntries, progress.partialFailedCount());
        List<Integer> mergeIndices = new ArrayList<>();
        for (int i : validIndices) {
            if (mergeChunkMap.containsKey(i)) {
                mergeIndices.add(i);
            }
        }
        progress = FaqImportProgresses.withValidationResults(progress, failedEntries, failedCount, partialFailedCount,
                mergeIndices, null);
        taskStore.saveProgress(progress);
        log.info("Append mode validation completed: total={}, valid={}, merge_candidates={}, failed={}, partial_failed={}",
                entries.size(), validIndices.size(), mergeCount, progress.failedCount(),
                progress.partialFailedCount());
        return validIndices;
    }

    List<Integer> validateReplaceMode(List<FaqEntryPayload> entries,
                                      FaqImportProgress progress) {
        FaqImportConflictValidator.BatchStdQPass pass =
                conflictValidator.stdQPassBatchOnly(entries, progress);
        List<Integer> validIndices = pass.validIndices();
        List<FaqFailedEntry> failedEntries = pass.failedEntries();

        Map<String, Integer> batchAllQuestions =
                conflictValidator.collectBatchQuestions(entries, validIndices);
        Map<Integer, List<String>> removedSimilarMap =
                conflictValidator.filterSimilarQuestionsBatchOnly(entries, validIndices, batchAllQuestions);
        Map<Integer, List<String>> removedNegativeMap =
                conflictValidator.filterNegativeQuestions(entries, validIndices);

        int partialFailedCount = conflictValidator.accumulatePartialFailures(entries, validIndices,
                removedSimilarMap, removedNegativeMap, failedEntries, progress.partialFailedCount());
        progress = FaqImportProgresses.withValidationResults(progress, failedEntries,
                pass.failedCount(), partialFailedCount, null, null);
        taskStore.saveProgress(progress);
        return validIndices;
    }
}
