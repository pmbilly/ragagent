package com.ragagent.knowledge.service.faq;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.faq.FaqChunkMetadata;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import com.ragagent.knowledge.dto.faq.FaqFailedEntry;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * FAQ 导入的 **append 特有校验面**：与既有库的标准问冲突 / merge 候选检测、
 * 带 merge 豁免的相似问过滤、以及合并候选的后校验。
 *
 * <p>批内冲突与反例等共同规则在 {@link FaqImportConflictValidator}；
 * 编排与进度落库在 {@link FaqImportValidator}。</p>
 */
@Component
final class FaqImportMergeValidator {

    private final FaqChunkCodec faqChunkCodec;

    FaqImportMergeValidator(FaqChunkCodec faqChunkCodec) {
        this.faqChunkCodec = faqChunkCodec;
    }

    /** 第一遍：基础格式 + 批次内标准问去重 + merge 候选 / 既有库冲突。 */
    record StdQPass(
            List<Integer> validIndices,
            Map<Integer, Chunk> mergeChunkMap,
            List<FaqFailedEntry> failedEntries,
            int failedCount) {
    }

    StdQPass validateStandardQuestions(List<FaqEntryPayload> entries,
                                       FaqImportProgress progress,
                                       FaqImportExistingIndex.Index index) {
        Map<Integer, Chunk> mergeChunkMap = new LinkedHashMap<>();
        Map<String, Integer> batchStandardQuestions = new LinkedHashMap<>();
        List<Integer> validIndices = new ArrayList<>();
        List<FaqFailedEntry> failedEntries = new ArrayList<>(progress.failedEntries() == null
                ? List.of() : progress.failedEntries());
        int failedCount = progress.failedCount();
        for (int i = 0; i < entries.size(); i++) {
            FaqEntryPayload entry = entries.get(i);
            String basicError = FaqImportConflictValidator.validateEntryPayloadBasic(entry);
            if (basicError != null) {
                failedCount++;
                failedEntries.add(FaqImportConflictValidator.failedEntry(
                        i, basicError, entry, "pre_validation"));
                continue;
            }
            String standardQ = FaqChunkMetadata.trimSpace(entry.standardQuestion());
            Integer firstIdx = batchStandardQuestions.get(standardQ);
            if (firstIdx != null) {
                failedCount++;
                failedEntries.add(FaqImportConflictValidator.failedEntry(i,
                        "标准问冲突：与批次内第 " + (firstIdx + 1) + " 条标准问重复", entry, "pre_validation"));
                continue;
            }
            Chunk mergeChunk = index.stdQToChunk().get(standardQ);
            if (mergeChunk != null) {
                mergeChunkMap.put(i, mergeChunk);
            } else if (index.questionToChunkId().containsKey(standardQ)) {
                String conflictChunkId = index.questionToChunkId().get(standardQ);
                String conflictStdQ = index.chunkIdToStdQ().getOrDefault(conflictChunkId, "");
                failedCount++;
                failedEntries.add(FaqImportConflictValidator.failedEntry(i,
                        "标准问冲突：与知识库中标准问“" + conflictStdQ + "”的相似问“"
                                + standardQ + "”重复", entry, "pre_validation"));
                continue;
            }
            batchStandardQuestions.put(standardQ, i);
            validIndices.add(i);
        }
        return new StdQPass(validIndices, mergeChunkMap, failedEntries, failedCount);
    }

    /** 相似问冲突（带 merge 豁免）：返回被移除的相似问（行 → 原因）。 */
    Map<Integer, List<String>> filterSimilarQuestions(List<FaqEntryPayload> entries,
                                                      List<Integer> validIndices,
                                                      FaqImportExistingIndex.Index index,
                                                      Map<Integer, Chunk> mergeChunkMap,
                                                      Map<String, Integer> batchAllQuestions) {
        Map<Integer, List<String>> removedSimilarMap = new LinkedHashMap<>();
        for (int i : validIndices) {
            FaqEntryPayload entry = entries.get(i);
            String standardQ = FaqChunkMetadata.trimSpace(entry.standardQuestion());
            Set<String> ownChunkQuestions = mergeChunkMap.containsKey(i)
                    ? index.chunkQuestions().get(IdCodec.format(mergeChunkMap.get(i).getId())) : null;

            List<String> validSimilar = new ArrayList<>();
            List<String> removed = new ArrayList<>();
            if (entry.similarQuestions() != null) {
                for (String qRaw : entry.similarQuestions()) {
                    String q = FaqChunkMetadata.trimSpace(qRaw);
                    if (q.isEmpty()) {
                        continue;
                    }
                    if (q.equals(standardQ)) {
                        removed.add("「相似问冲突」：“" + q + "”与本条“标准问”冲突");
                        continue;
                    }
                    if (index.questionToChunkId().containsKey(q)) {
                        if (ownChunkQuestions != null && ownChunkQuestions.contains(q)) {
                            validSimilar.add(q);
                            continue;
                        }
                        removed.add("「相似问冲突」：“" + q + "”与知识库已有“标准问/相似问”冲突");
                        continue;
                    }
                    Integer firstIdx = batchAllQuestions.get(q);
                    if (firstIdx != null && firstIdx != i) {
                        removed.add("「相似问冲突」：“" + q + "”与第 " + (firstIdx + 1)
                                + " 行“标准问/相似问”冲突");
                        continue;
                    }
                    validSimilar.add(q);
                }
            }
            if (entry.similarQuestions() != null) {
                entries.get(i).similarQuestions().clear();
                entries.get(i).similarQuestions().addAll(validSimilar);
            } else if (!validSimilar.isEmpty()) {
                entries.set(i, new FaqEntryPayload(entry.id(), entry.standardQuestion(),
                        validSimilar, entry.negativeQuestions(), entry.answers(), entry.answerStrategy(),
                        entry.tagId(), entry.tagName(), entry.enabled(), entry.recommended()));
            }
            if (!removed.isEmpty()) {
                removedSimilarMap.put(i, removed);
            }
        }
        return removedSimilarMap;
    }

    /** 第五遍：合并候选的后校验；失败行移出合并集与有效集。 */
    record PostValidation(int mergeCount, int failedCount) {
    }

    PostValidation postValidateMerges(List<FaqEntryPayload> entries,
                                      List<Integer> validIndices,
                                      Map<Integer, Chunk> mergeChunkMap,
                                      List<FaqFailedEntry> failedEntries) {
        Set<Integer> postValidationFailed = new LinkedHashSet<>();
        int mergeCount = 0;
        int failedCount = 0;
        for (int i : validIndices) {
            Chunk mergeChunk = mergeChunkMap.get(i);
            if (mergeChunk == null) {
                continue;
            }
            FaqChunkMetadata existingMeta = faqChunkCodec.sanitizedFaqMetadata(mergeChunk);
            if (existingMeta == null) {
                continue;
            }
            FaqEntryPayload entry = entries.get(i);
            List<String> mergedSimilar = FaqImportConflictValidator.unionStrings(
                    existingMeta.similarQuestions, entry.similarQuestions());
            List<String> mergedNegative = FaqImportConflictValidator.unionStrings(
                    existingMeta.negativeQuestions, entry.negativeQuestions());
            Set<String> mergedPositiveSet = new LinkedHashSet<>();
            mergedPositiveSet.add(existingMeta.standardQuestion);
            mergedPositiveSet.addAll(mergedSimilar);
            List<String> conflictingNegatives = new ArrayList<>();
            for (String q : mergedNegative) {
                if (mergedPositiveSet.contains(q)) {
                    conflictingNegatives.add(q);
                }
            }
            if (!conflictingNegatives.isEmpty()) {
                postValidationFailed.add(i);
                mergeChunkMap.remove(i);
                failedCount++;
                failedEntries.add(FaqImportConflictValidator.failedEntry(i,
                        "后校验失败：合并后反例「" + String.join("、", conflictingNegatives) + "」与相似问冲突",
                        entry, "post_validation"));
            } else {
                mergeCount++;
            }
        }
        validIndices.removeIf(postValidationFailed::contains);
        return new PostValidation(mergeCount, failedCount);
    }
}
