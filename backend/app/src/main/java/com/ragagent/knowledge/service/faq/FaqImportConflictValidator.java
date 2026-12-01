package com.ragagent.knowledge.service.faq;

import com.ragagent.knowledge.api.faq.FaqChunkMetadata;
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
 * FAQ 导入的**共同冲突校验面**（append/replace 共用）：基础 payload 校验、
 * 批次内标准问去重、批次问题收集、replace 的批内相似问过滤、反例过滤与
 * 部分失败累计；失败条目工厂与字符串并集工具也归此。
 *
 * <p>append 特有的「与既有库冲突 / merge 候选 / 合并后校验」在
 * {@link FaqImportMergeValidator}。</p>
 */
@Component
final class FaqImportConflictValidator {

    /** replace 模式的标准问遍：基础格式 + 批内标准问去重（不查既有库）。 */
    record BatchStdQPass(List<Integer> validIndices,
                         List<FaqFailedEntry> failedEntries,
                         int failedCount) {
    }

    BatchStdQPass stdQPassBatchOnly(List<FaqEntryPayload> entries,
                                    FaqImportProgress progress) {
        Map<String, Integer> batchStandardQuestions = new LinkedHashMap<>();
        List<Integer> validIndices = new ArrayList<>();
        List<FaqFailedEntry> failedEntries = new ArrayList<>(progress.failedEntries() == null
                ? List.of() : progress.failedEntries());
        int failedCount = progress.failedCount();
        for (int i = 0; i < entries.size(); i++) {
            FaqEntryPayload entry = entries.get(i);
            String basicError = validateEntryPayloadBasic(entry);
            if (basicError != null) {
                failedCount++;
                failedEntries.add(failedEntry(i, basicError, entry, null));
                continue;
            }
            String standardQ = FaqChunkMetadata.trimSpace(entry.standardQuestion());
            Integer firstIdx = batchStandardQuestions.get(standardQ);
            if (firstIdx != null) {
                failedCount++;
                failedEntries.add(failedEntry(i,
                        "标准问冲突：与批次内第 " + (firstIdx + 1) + " 条标准问重复", entry, null));
                continue;
            }
            batchStandardQuestions.put(standardQ, i);
            validIndices.add(i);
        }
        return new BatchStdQPass(validIndices, failedEntries, failedCount);
    }

    /** 批次内所有问题（标准问 + 相似问）→ 首条出现行。 */
    Map<String, Integer> collectBatchQuestions(List<FaqEntryPayload> entries,
                                               List<Integer> validIndices) {
        Map<String, Integer> batchAllQuestions = new LinkedHashMap<>();
        for (int i : validIndices) {
            FaqEntryPayload entry = entries.get(i);
            batchAllQuestions.putIfAbsent(FaqChunkMetadata.trimSpace(entry.standardQuestion()), i);
            if (entry.similarQuestions() != null) {
                for (String q : entry.similarQuestions()) {
                    String t = FaqChunkMetadata.trimSpace(q);
                    if (!t.isEmpty()) {
                        batchAllQuestions.putIfAbsent(t, i);
                    }
                }
            }
        }
        return batchAllQuestions;
    }

    /** replace 的相似问过滤：只查批内冲突与本条标准问（replace 不查既有库）。 */
    Map<Integer, List<String>> filterSimilarQuestionsBatchOnly(
            List<FaqEntryPayload> entries,
            List<Integer> validIndices,
            Map<String, Integer> batchAllQuestions) {
        Map<Integer, List<String>> removedSimilarMap = new LinkedHashMap<>();
        for (int i : validIndices) {
            FaqEntryPayload entry = entries.get(i);
            String standardQ = FaqChunkMetadata.trimSpace(entry.standardQuestion());
            List<String> validSimilar = new ArrayList<>();
            List<String> removed = new ArrayList<>();
            if (entry.similarQuestions() != null) {
                for (String qRaw : entry.similarQuestions()) {
                    String q = FaqChunkMetadata.trimSpace(qRaw);
                    if (q.isEmpty()) {
                        continue;
                    }
                    Integer firstIdx = batchAllQuestions.get(q);
                    if (firstIdx != null && firstIdx != i) {
                        removed.add("「相似问冲突」：“" + q + "”与第 " + (firstIdx + 1)
                                + " 行“标准问/相似问”冲突");
                        continue;
                    }
                    if (q.equals(standardQ)) {
                        removed.add("「相似问冲突」：“" + q + "”与本条“标准问”冲突");
                        continue;
                    }
                    validSimilar.add(q);
                }
            }
            if (entry.similarQuestions() != null) {
                entries.get(i).similarQuestions().clear();
                entries.get(i).similarQuestions().addAll(validSimilar);
            }
            if (!removed.isEmpty()) {
                removedSimilarMap.put(i, removed);
            }
        }
        return removedSimilarMap;
    }

    /** 反例冲突（只检查新条目自身数据）；返回被移除的反例。 */
    Map<Integer, List<String>> filterNegativeQuestions(List<FaqEntryPayload> entries,
                                                       List<Integer> validIndices) {
        Map<Integer, List<String>> removedNegativeMap = new LinkedHashMap<>();
        for (int i : validIndices) {
            FaqEntryPayload entry = entries.get(i);
            String standardQ = FaqChunkMetadata.trimSpace(entry.standardQuestion());
            Set<String> currentQAQuestions = new LinkedHashSet<>();
            currentQAQuestions.add(standardQ);
            if (entry.similarQuestions() != null) {
                currentQAQuestions.addAll(entry.similarQuestions());
            }
            List<String> validNegative = new ArrayList<>();
            List<String> removed = new ArrayList<>();
            if (entry.negativeQuestions() != null) {
                for (String qRaw : entry.negativeQuestions()) {
                    String q = FaqChunkMetadata.trimSpace(qRaw);
                    if (q.isEmpty()) {
                        continue;
                    }
                    if (currentQAQuestions.contains(q)) {
                        removed.add("「反例冲突」：“" + q + "”与本条“标准问/相似问”冲突");
                        continue;
                    }
                    validNegative.add(q);
                }
            }
            if (entry.negativeQuestions() != null) {
                entries.get(i).negativeQuestions().clear();
                entries.get(i).negativeQuestions().addAll(validNegative);
            }
            if (!removed.isEmpty()) {
                removedNegativeMap.put(i, removed);
            }
        }
        return removedNegativeMap;
    }

    /** 部分失败累计（append/replace 同款）：被移除的相似问/反例进失败条目并计数。 */
    int accumulatePartialFailures(List<FaqEntryPayload> entries,
                                  List<Integer> validIndices,
                                  Map<Integer, List<String>> removedSimilarMap,
                                  Map<Integer, List<String>> removedNegativeMap,
                                  List<FaqFailedEntry> failedEntries,
                                  int partialFailedCount) {
        for (int i : validIndices) {
            List<String> removedSimilar = removedSimilarMap.get(i);
            List<String> removedNegative = removedNegativeMap.get(i);
            if ((removedSimilar != null && !removedSimilar.isEmpty())
                    || (removedNegative != null && !removedNegative.isEmpty())) {
                failedEntries.add(partialFailedEntry(i, entries.get(i),
                        removedSimilar == null ? List.of() : removedSimilar,
                        removedNegative == null ? List.of() : removedNegative));
                partialFailedCount++;
            }
        }
        return partialFailedCount;
    }

    static String validateEntryPayloadBasic(FaqEntryPayload entry) {
        if (entry == null) {
            return "条目不能为空";
        }
        String standardQ = FaqChunkMetadata.trimSpace(entry.standardQuestion());
        if (standardQ.isEmpty()) {
            return "标准问不能为空";
        }
        if (entry.answers() == null || entry.answers().isEmpty()) {
            return "答案不能为空";
        }
        boolean hasValidAnswer = false;
        for (String a : entry.answers()) {
            if (!FaqChunkMetadata.trimSpace(a).isEmpty()) {
                hasValidAnswer = true;
                break;
            }
        }
        if (!hasValidAnswer) {
            return "答案不能全为空";
        }
        return null;
    }

    static List<String> unionStrings(List<String> a, List<String> b) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String s0 : a == null ? new String[0] : a.toArray(new String[0])) {
            String t = FaqChunkMetadata.trimSpace(s0);
            if (!t.isEmpty() && seen.add(t)) {
                result.add(t);
            }
        }
        for (String s0 : b == null ? new String[0] : b.toArray(new String[0])) {
            String t = FaqChunkMetadata.trimSpace(s0);
            if (!t.isEmpty() && seen.add(t)) {
                result.add(t);
            }
        }
        return result;
    }

    static FaqFailedEntry failedEntry(int idx, String reason, FaqEntryPayload entry,
                                      String failureType) {
        boolean answerAll = FaqChunkMetadata.ANSWER_STRATEGY_ALL.equals(entry.answerStrategy());
        boolean isDisabled = entry.enabled() != null && !entry.enabled();
        return new FaqFailedEntry(idx, reason, failureType, false,
                entry.tagName(), FaqChunkMetadata.trimSpace(entry.standardQuestion()),
                entry.similarQuestions(), entry.negativeQuestions(), entry.answers(),
                answerAll, isDisabled, null, null);
    }

    static FaqFailedEntry partialFailedEntry(int idx, FaqEntryPayload entry,
                                             List<String> removedSimilar, List<String> removedNegative) {
        boolean answerAll = FaqChunkMetadata.ANSWER_STRATEGY_ALL.equals(entry.answerStrategy());
        boolean isDisabled = entry.enabled() != null && !entry.enabled();
        List<String> summary = new ArrayList<>();
        if (!removedSimilar.isEmpty()) {
            summary.add(removedSimilar.size() + "条相似问被移除");
        }
        if (!removedNegative.isEmpty()) {
            summary.add(removedNegative.size() + "条反例被移除");
        }
        List<String> reasonParts = new ArrayList<>();
        reasonParts.add("部分成功：" + String.join("，", summary));
        if (!removedSimilar.isEmpty()) {
            reasonParts.add(String.join("; ", removedSimilar));
        }
        if (!removedNegative.isEmpty()) {
            reasonParts.add(String.join("; ", removedNegative));
        }
        return new FaqFailedEntry(idx, String.join(" | ", reasonParts), null, true,
                entry.tagName(), FaqChunkMetadata.trimSpace(entry.standardQuestion()),
                entry.similarQuestions(), entry.negativeQuestions(), entry.answers(),
                answerAll, isDisabled, removedSimilar, removedNegative);
    }
}
