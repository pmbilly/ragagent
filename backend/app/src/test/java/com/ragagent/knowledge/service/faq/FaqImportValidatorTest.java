package com.ragagent.knowledge.service.faq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.faq.FaqChunkMetadata;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.repository.FaqChunkRepository;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 导入校验面回归：标准问批内重复、相似问/反例冲突、既有库冲突、append merge
 * 候选与合并后校验、partial failure 计数、replace 不查既有库。
 */
class FaqImportValidatorTest {

    private static final long KB = 901L;

    private FaqChunkCodec codec;
    private FaqChunkRepository chunkRepository;
    private FaqImportTaskStore taskStore;
    private FaqImportValidator validator;

    @BeforeEach
    void setUp() {
        codec = mock(FaqChunkCodec.class);
        chunkRepository = mock(FaqChunkRepository.class);
        taskStore = mock(FaqImportTaskStore.class);
        validator = new FaqImportValidator(
                new FaqImportExistingIndex(codec, chunkRepository),
                new FaqImportConflictValidator(),
                new FaqImportMergeValidator(codec),
                taskStore);
    }

    // ── append ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("append：批内标准问重复 → 后出现行失败")
    void appendBatchDuplicateStandardQuestionFails() {
        List<Integer> valid = validator.validateAppendMode(TENANT, IdCodec.format(KB),
                List.of(entry("q1", List.of(), List.of()), entry("q1", List.of(), List.of())),
                progress(2));

        assertThat(valid).containsExactly(0);
        FaqImportProgress saved = lastSaved();
        assertThat(saved.failedCount()).isEqualTo(1);
        assertThat(saved.failedEntries()).singleElement().satisfies(f -> {
            assertThat(f.index()).isEqualTo(1);
            assertThat(f.reason()).contains("批次内第 1 条标准问重复");
            assertThat(f.failureType()).isEqualTo("pre_validation");
        });
        assertThat(saved.partialFailedCount()).isZero();
    }

    @Test
    @DisplayName("append：标准问命中既有库标准问 → merge 候选，自身相似问获豁免")
    void appendExistingStandardQuestionBecomesMergeCandidate() {
        existingChunk(1L, "q1", List.of("s1"), List.of());
        List<Integer> valid = validator.validateAppendMode(TENANT, IdCodec.format(KB),
                List.of(entry("q1", List.of("s1"), List.of())), progress(1));

        assertThat(valid).containsExactly(0);
        FaqImportProgress saved = lastSaved();
        assertThat(saved.mergeEntryIndices()).containsExactly(0);
        assertThat(saved.failedCount()).isZero();
        assertThat(saved.partialFailedCount()).isZero();
    }

    @Test
    @DisplayName("append：标准问与既有库相似问冲突 → 失败")
    void appendStandardQuestionConflictsWithExistingSimilar() {
        existingChunk(1L, "q1", List.of("s9"), List.of());
        List<Integer> valid = validator.validateAppendMode(TENANT, IdCodec.format(KB),
                List.of(entry("s9", List.of(), List.of())), progress(1));

        assertThat(valid).isEmpty();
        assertThat(lastSaved().failedEntries()).singleElement().satisfies(f -> {
            assertThat(f.reason()).contains("相似问“s9”重复");
            assertThat(f.failureType()).isEqualTo("pre_validation");
        });
    }

    @Test
    @DisplayName("append：相似问与既有库冲突 → 移除并记 partial failure")
    void appendSimilarConflictWithExistingRemovedAsPartialFailure() {
        existingChunk(1L, "q1", List.of("s1"), List.of());
        List<Integer> valid = validator.validateAppendMode(TENANT, IdCodec.format(KB),
                List.of(entry("q2", List.of("s1", "ok"), List.of())), progress(1));

        assertThat(valid).containsExactly(0);
        FaqImportProgress saved = lastSaved();
        assertThat(saved.partialFailedCount()).isEqualTo(1);
        assertThat(saved.failedEntries()).singleElement().satisfies(f -> {
            assertThat(f.partialFailure()).isTrue();
            assertThat(f.removedSimilarQuestions()).singleElement()
                    .asString().contains("“s1”与知识库已有");
            assertThat(f.reason()).contains("部分成功");
        });
    }

    @Test
    @DisplayName("append：相似问与批内其他行冲突 → 移除并记 partial failure")
    void appendSimilarConflictWithinBatchRemoved() {
        List<Integer> valid = validator.validateAppendMode(TENANT, IdCodec.format(KB),
                List.of(entry("q1", List.of(), List.of()),
                        entry("q2", List.of("q1"), List.of())), progress(2));

        assertThat(valid).containsExactly(0, 1);
        FaqImportProgress saved = lastSaved();
        assertThat(saved.partialFailedCount()).isEqualTo(1);
        assertThat(saved.failedEntries()).singleElement().satisfies(f -> {
            assertThat(f.index()).isEqualTo(1);
            assertThat(f.reason()).contains("与第 1 行“标准问/相似问”冲突");
        });
    }

    @Test
    @DisplayName("append：反例与本条标准问/相似问冲突 → 移除并记 partial failure")
    void appendNegativeConflictRemovedAsPartialFailure() {
        List<Integer> valid = validator.validateAppendMode(TENANT, IdCodec.format(KB),
                List.of(entry("q1", List.of("s1"), List.of("q1", "s1", "n1"))), progress(1));

        assertThat(valid).containsExactly(0);
        FaqImportProgress saved = lastSaved();
        assertThat(saved.partialFailedCount()).isEqualTo(1);
        assertThat(saved.failedEntries()).singleElement().satisfies(f -> {
            assertThat(f.removedNegativeQuestions()).hasSize(2)
                    .allSatisfy(r -> assertThat(r).contains("「反例冲突」"));
            assertThat(f.reason()).contains("2条反例被移除");
        });
    }

    @Test
    @DisplayName("append：合并后反例与相似问冲突 → 后校验失败且移出合并集")
    void appendMergePostValidationFailureRemovesMergeCandidate() {
        existingChunk(1L, "q1", List.of(), List.of("n1"));
        // 条目相似问 n1 与既有反例 n1 合并后冲突 → 后校验失败
        List<Integer> valid = validator.validateAppendMode(TENANT, IdCodec.format(KB),
                List.of(entry("q1", List.of("n1"), List.of())), progress(1));

        assertThat(valid).isEmpty();
        FaqImportProgress saved = lastSaved();
        assertThat(saved.mergeEntryIndices()).isEmpty();
        assertThat(saved.failedCount()).isEqualTo(1);
        assertThat(saved.failedEntries()).singleElement().satisfies(f -> {
            assertThat(f.failureType()).isEqualTo("post_validation");
            assertThat(f.reason()).contains("后校验失败");
        });
    }

    // ── replace ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("replace 全流程：批内冲突移除相似问/反例，不查既有库")
    void replaceFullFlowIgnoresExistingLibrary() {
        existingChunk(1L, "q1", List.of("s1"), List.of());
        List<Integer> valid = validator.validateReplaceMode(
                List.of(entry("q1", List.of("s1"), List.of()),
                        entry("q2", List.of("q1"), List.of("q2"))),
                progress(2));

        assertThat(valid).containsExactly(0, 1);
        FaqImportProgress saved = lastSaved();
        assertThat(saved.failedCount()).isZero();
        assertThat(saved.partialFailedCount()).isEqualTo(1);
        assertThat(saved.failedEntries()).singleElement().satisfies(f -> {
            assertThat(f.index()).isEqualTo(1);
            assertThat(f.removedSimilarQuestions()).singleElement()
                    .asString().contains("“q1”与第 1 行");
            assertThat(f.removedNegativeQuestions()).singleElement()
                    .asString().contains("“q2”与本条");
        });
        assertThat(saved.mergeEntryIndices()).isNull();
    }

    @Test
    @DisplayName("replace：批内标准问重复 → 后出现行失败")
    void replaceBatchDuplicateStandardQuestionFails() {
        List<Integer> valid = validator.validateReplaceMode(
                List.of(entry("q1", List.of(), List.of()), entry("q1", List.of(), List.of())),
                progress(2));

        assertThat(valid).containsExactly(0);
        assertThat(lastSaved().failedCount()).isEqualTo(1);
    }

    // ── 基础校验 ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("基础校验：空标准问/空答案 → 失败原因保持原文案")
    void basicPayloadValidationKeepsOriginalMessages() {
        FaqEntryPayload emptyStandard = new FaqEntryPayload(0L, "", new ArrayList<>(),
                new ArrayList<>(), new ArrayList<>(List.of("a")), null, 0, "", true, false);
        FaqEntryPayload emptyAnswer = new FaqEntryPayload(1L, "q2", new ArrayList<>(),
                new ArrayList<>(), new ArrayList<>(List.of(" ")), null, 0, "", true, false);

        List<Integer> valid = validator.validateAppendMode(TENANT, IdCodec.format(KB),
                List.of(emptyStandard, emptyAnswer), progress(2));

        assertThat(valid).isEmpty();
        FaqImportProgress saved = lastSaved();
        assertThat(saved.failedEntries()).extracting(f -> f.reason())
                .containsExactly("标准问不能为空", "答案不能全为空");
        assertThat(saved.failedCount()).isEqualTo(2);
    }

    // ── 夹具 ────────────────────────────────────────────────────────────────

    private static final long TENANT = 10002L;

    private static FaqEntryPayload entry(String standardQ, List<String> similar,
                                         List<String> negative) {
        return new FaqEntryPayload(0L, standardQ, new ArrayList<>(similar),
                new ArrayList<>(negative), new ArrayList<>(List.of("a")), null, 0, "", true, false);
    }

    private void existingChunk(long id, String standardQ, List<String> similar,
                               List<String> negative) {
        Chunk chunk = new Chunk();
        chunk.setId(id);
        FaqChunkMetadata meta = new FaqChunkMetadata();
        meta.standardQuestion = standardQ;
        meta.similarQuestions = similar;
        meta.negativeQuestions = negative;
        meta.answers = List.of("a");
        when(codec.sanitizedFaqMetadata(chunk)).thenReturn(meta);
        when(chunkRepository.listAllFAQChunksWithMetadataByKnowledgeBaseId(KB))
                .thenReturn(List.of(chunk));
    }

    private static FaqImportProgress progress(int total) {
        return new FaqImportProgress("task-1", IdCodec.format(KB), "k-faq", "processing", 0, total, 0, 0, 0, 0, 0,
                new ArrayList<>(), null, null, null, null, 0, 0, null, "", "", 1L, 1L,
                false, null, null, null, 0);
    }

    private FaqImportProgress lastSaved() {
        ArgumentCaptor<FaqImportProgress> saved = ArgumentCaptor.forClass(FaqImportProgress.class);
        org.mockito.Mockito.verify(taskStore, org.mockito.Mockito.atLeastOnce())
                .saveProgress(saved.capture());
        List<FaqImportProgress> all = saved.getAllValues();
        assertThat(all).isNotEmpty();
        return all.get(all.size() - 1);
    }
}
