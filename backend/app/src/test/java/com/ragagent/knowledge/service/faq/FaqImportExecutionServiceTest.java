package com.ragagent.knowledge.service.faq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.access.FaqGuard;
import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import com.ragagent.knowledge.dto.faq.FaqFailedEntry;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.modelruntime.api.ModelRowView;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 导入执行面：dry-run 不写库、批次失败落 failed 终态并释放 running 锁；
 *  全部异常路径统一落 failed、保留最新进度并条件清锁（N1 行为收口）。 */
class FaqImportExecutionServiceTest {

    private static final long TENANT = 10002L;
    private static final long KB_ID = 901L;
    private static final long DOC_ID = 1001L;
    private static final long OTHER_KB_ID = 902L;
    /** 任务载荷/进度仍用字符串 ID：由领域 Long ID 格式化得到。 */
    private static final String KB = IdCodec.format(KB_ID);
    private static final String KNOWLEDGE = IdCodec.format(DOC_ID);

    private FaqGuard faqGuard;
    private KnowledgeRepository knowledgeRepository;
    private FaqImportValidator validator;
    private FaqImportBatchService batchService;
    private FaqImportTaskStore taskStore;
    private FaqIndexWriter faqIndexWriter;
    private KnowledgeTagRepository tagRepository;
    private FaqImportFailureCsvExporter csvExporter;
    private FaqImportResultWriter resultWriter;
    private FaqImportExecutionService execution;

    @BeforeEach
    void setUp() {
        faqGuard = mock(FaqGuard.class);
        knowledgeRepository = mock(KnowledgeRepository.class);
        validator = mock(FaqImportValidator.class);
        batchService = mock(FaqImportBatchService.class);
        taskStore = mock(FaqImportTaskStore.class);
        faqIndexWriter = mock(FaqIndexWriter.class);
        tagRepository = mock(KnowledgeTagRepository.class);
        csvExporter = mock(FaqImportFailureCsvExporter.class);
        resultWriter = mock(FaqImportResultWriter.class);
        FaqImportFinalizeService finalizeService = new FaqImportFinalizeService(
                csvExporter, resultWriter, tagRepository, taskStore);
        execution = new FaqImportExecutionService(faqGuard, knowledgeRepository, validator,
                batchService, taskStore, faqIndexWriter, finalizeService);
    }

    @Test
    @DisplayName("dry-run：只校验并 completed，不写导入结果、不进入批次")
    void dryRunDoesNotPersistImportResult() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenReturn(List.of());
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());

        execution.processImport(job(true));

        verify(batchService, never()).executeImportBatches(any(), any(), any(), any(), any());
        verify(resultWriter, never()).saveImportResultToDatabase(any(), any(), anyInt());
        ArgumentCaptor<FaqImportProgress> saved = ArgumentCaptor.forClass(FaqImportProgress.class);
        verify(taskStore, org.mockito.Mockito.atLeastOnce()).saveProgress(saved.capture());
        assertThat(saved.getAllValues()).last()
                .extracting(FaqImportProgress::status).isEqualTo("completed");
        verify(taskStore).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
    }

    @Test
    @DisplayName("批次失败：落 failed 终态并释放 running 锁，不静默成功")
    void batchFailureMarksTaskFailed() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenReturn(List.of(0));
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());
        when(faqIndexWriter.requireEmbeddingModel(any())).thenReturn(mock(ModelRowView.class));
        when(batchService.executeImportBatches(any(), any(), any(), any(), any()))
                .thenThrow(new FaqImportBatchFailure(pendingProgress(), "FAQ import failed: boom"));

        execution.processImport(job(false));

        ArgumentCaptor<FaqImportProgress> saved = ArgumentCaptor.forClass(FaqImportProgress.class);
        verify(taskStore, org.mockito.Mockito.atLeastOnce()).saveProgress(saved.capture());
        assertThat(saved.getAllValues()).last().satisfies(p -> {
            assertThat(p.status()).isEqualTo("failed");
            assertThat(p.error()).isEqualTo("FAQ import failed: boom");
        });
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
        verify(resultWriter, never()).saveImportResultToDatabase(any(), any(), anyInt());
    }

    // ── N1：异常路径统一落 failed 终态 ────────────────────────────────

    @Test
    @DisplayName("KB 校验失败：落 failed、条件清锁一次，不进入 validator/batch")
    void kbValidationFailureMarksTaskFailed() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID))
                .thenThrow(BizException.of(KnowledgeCode.FAQ_KNOWLEDGE_MISSING, 404));
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());

        execution.processImport(job(false));

        assertThat(lastSaved().status()).isEqualTo("failed");
        assertThat(lastSaved().error()).isNotBlank();
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
        verify(validator, never()).validateAppendMode(anyLong(), anyString(), any(), any());
        verify(batchService, never()).executeImportBatches(any(), any(), any(), any(), any());
        assertThat(TenantContext.currentTenantId()).isNull();
    }

    @Test
    @DisplayName("文档不存在：落 failed 并清锁")
    void missingDocumentMarksTaskFailed() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(null);
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());

        execution.processImport(job(false));

        assertThat(lastSaved().status()).isEqualTo("failed");
        assertThat(lastSaved().error()).isNotBlank();
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
    }

    @Test
    @DisplayName("文档租户不匹配：落 failed 并清锁")
    void documentTenantMismatchMarksTaskFailed() {
        Knowledge k = faqKnowledge();
        k.setTenantId(999L);
        assertDocumentMismatchMarksTaskFailed(k);
    }

    @Test
    @DisplayName("文档 KB 不匹配：落 failed 并清锁")
    void documentKbMismatchMarksTaskFailed() {
        Knowledge k = faqKnowledge();
        k.setKnowledgeBaseId(OTHER_KB_ID);
        assertDocumentMismatchMarksTaskFailed(k);
    }

    @Test
    @DisplayName("文档类型不是 FAQ：落 failed 并清锁")
    void documentTypeMismatchMarksTaskFailed() {
        Knowledge k = faqKnowledge();
        k.setType("text");
        assertDocumentMismatchMarksTaskFailed(k);
    }

    private void assertDocumentMismatchMarksTaskFailed(Knowledge knowledge) {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(knowledge);
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());

        execution.processImport(job(false));

        assertThat(lastSaved().status()).isEqualTo("failed");
        assertThat(lastSaved().error()).isNotBlank();
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
        verify(validator, never()).validateAppendMode(anyLong(), anyString(), any(), any());
    }

    @Test
    @DisplayName("validator 崩溃：落 failed 并清锁，不执行 completed 收尾")
    void validatorCrashMarksTaskFailed() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenThrow(new RuntimeException("validator boom"));
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());

        execution.processImport(job(false));

        assertThat(lastSaved().status()).isEqualTo("failed");
        assertThat(lastSaved().error()).isNotBlank();
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
        verify(resultWriter, never()).saveImportResultToDatabase(any(), any(), anyInt());
        verify(csvExporter, never()).generateFailedEntriesCsv(anyLong(), anyString(), any());
        assertThat(TenantContext.currentTenantId()).isNull();
    }

    @Test
    @DisplayName("validator 崩溃前已写入失败条目：failed 保留存储里的最新进度")
    void validatorCrashKeepsLatestStoredProgress() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenThrow(new RuntimeException("validator boom mid-way"));
        when(taskStore.getProgress("task-1")).thenReturn(progressWithFailedEntries());

        execution.processImport(job(false));

        assertThat(lastSaved()).satisfies(p -> {
            assertThat(p.status()).isEqualTo("failed");
            assertThat(p.failedEntries()).hasSize(1);
            assertThat(p.failedCount()).isEqualTo(1);
            assertThat(p.error()).isNotBlank();
        });
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
    }

    @Test
    @DisplayName("存储无进度时崩溃兜底：按 job 构造身份齐全的 failed，无 NPE")
    void validatorCrashWithoutStoredProgressBuildsIdentityFallback() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenThrow(new RuntimeException("validator boom"));
        // getProgress 未打桩 → 返回 null

        execution.processImport(job(true));

        assertThat(lastSaved()).satisfies(p -> {
            assertThat(p.status()).isEqualTo("failed");
            assertThat(p.taskId()).isEqualTo("task-1");
            assertThat(p.kbId()).isEqualTo(KB);
            assertThat(p.knowledgeId()).isEqualTo(KNOWLEDGE);
            assertThat(p.total()).isEqualTo(1);
            assertThat(p.dryRun()).isTrue();
        });
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
    }

    @Test
    @DisplayName("结果落库失败：落 failed 并清锁，不出现 completed 终态")
    void resultSaveFailureMarksTaskFailed() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenReturn(List.of(0));
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());
        when(faqIndexWriter.requireEmbeddingModel(any())).thenReturn(mock(ModelRowView.class));
        when(batchService.executeImportBatches(any(), any(), any(), any(), any()))
                .thenReturn(importedProgress());
        doThrow(new RuntimeException("db down")).when(resultWriter)
                .saveImportResultToDatabase(any(), any(), anyInt());

        execution.processImport(job(false));

        assertThat(lastSaved().status()).isEqualTo("failed");
        assertThat(lastSaved().error()).isNotBlank();
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
        assertThat(TenantContext.currentTenantId()).isNull();
    }

    @Test
    @DisplayName("completed 发布后清锁失败：保持 completed 终态不被改写为 failed")
    void clearLockFailureAfterCompletedKeepsCompleted() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenReturn(List.of());
        when(taskStore.getProgress("task-1")).thenReturn(completedProgress());
        doThrow(new RuntimeException("lock release failed")).when(taskStore)
                .clearRunningInfoIfMatches(anyString(), anyString(), anyString(), anyLong());

        execution.processImport(job(true));

        assertThat(lastSaved().status()).isEqualTo("completed");
        assertThat(lastSaved().error()).isEmpty();
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
        assertThat(TenantContext.currentTenantId()).isNull();
    }

    /** 最近一次落库的进度快照。 */
    private FaqImportProgress lastSaved() {
        ArgumentCaptor<FaqImportProgress> saved = ArgumentCaptor.forClass(FaqImportProgress.class);
        verify(taskStore, org.mockito.Mockito.atLeastOnce()).saveProgress(saved.capture());
        List<FaqImportProgress> all = saved.getAllValues();
        assertThat(all).isNotEmpty();
        return all.get(all.size() - 1);
    }

    @Test
    @DisplayName("CSV 生成失败：落 failed 并清锁，不发布 completed")
    void csvExportFailureMarksTaskFailed() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenReturn(List.of(0));
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());
        when(faqIndexWriter.requireEmbeddingModel(any())).thenReturn(mock(ModelRowView.class));
        when(batchService.executeImportBatches(any(), any(), any(), any(), any()))
                .thenReturn(importedProgressWithFailures());
        doThrow(new RuntimeException("csv boom")).when(csvExporter)
                .generateFailedEntriesCsv(anyLong(), anyString(), any());

        execution.processImport(job(false));

        assertThat(lastSaved().status()).isEqualTo("failed");
        assertThat(lastSaved().error()).isNotBlank();
        verify(resultWriter, never()).saveImportResultToDatabase(any(), any(), anyInt());
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
    }

    @Test
    @DisplayName("replace 标签清理失败：落 failed 并清锁，不发布 completed")
    void replaceTagCleanupFailureMarksTaskFailed() {
        when(faqGuard.validateFAQKnowledgeBase(KB_ID)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC_ID)).thenReturn(faqKnowledge());
        when(validator.validateReplaceMode(any(), any())).thenReturn(List.of(0));
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());
        when(faqIndexWriter.requireEmbeddingModel(any())).thenReturn(mock(ModelRowView.class));
        when(batchService.executeImportBatches(any(), any(), any(), any(), any()))
                .thenReturn(importedProgress());
        doThrow(new RuntimeException("tag cleanup boom")).when(tagRepository)
                .deleteUnusedTags(anyLong(), anyLong());

        execution.processImport(job("replace", false));

        assertThat(lastSaved().status()).isEqualTo("failed");
        assertThat(lastSaved().error()).isNotBlank();
        verify(taskStore, times(1)).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
    }

    private static FaqImportJob job(boolean dryRun) {
        return job("append", dryRun);
    }

    private static FaqImportJob job(String mode, boolean dryRun) {
        FaqEntryPayload entry = new FaqEntryPayload(0L, "q", List.of(), List.of(),
                List.of("a"), null, 0, "", true, false);
        return new FaqImportJob(TENANT, "task-1", KB, KNOWLEDGE, mode, dryRun,
                1L, "instance-1", List.of(entry));
    }

    private static KnowledgeBase kb() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setTenantId(TENANT);
        kb.setType("faq");
        return kb;
    }

    private static Knowledge faqKnowledge() {
        Knowledge k = new Knowledge();
        k.setId(DOC_ID);
        k.setTenantId(TENANT);
        k.setKnowledgeBaseId(KB_ID);
        k.setType("faq");
        return k;
    }

    private static FaqImportProgress pendingProgress() {
        return new FaqImportProgress("task-1", KB, KNOWLEDGE, "pending", 0, 1, 0, 0, 0, 0, 0,
                new ArrayList<>(), null, null, null, null, 0, 0, null, "", "", 1L, 1L,
                false, null, null, null, 0);
    }

    /** 校验中途已写入一条失败条目的「最新存储进度」。 */
    private static FaqImportProgress progressWithFailedEntries() {
        FaqFailedEntry failed = new FaqFailedEntry(0, "标准问重复", "duplicate", false,
                null, "q", List.of(), List.of(), List.of("a"), true, false, List.of(), List.of());
        return new FaqImportProgress("task-1", KB, KNOWLEDGE, "processing", 0, 1, 0, 0, 1, 0, 0,
                new ArrayList<>(List.of(failed)), null, null, null, null, 0, 0, null,
                "正在验证条目...", "", 1L, 1L, false, null, null, null, 0);
    }

    /** 批次执行完成、尚未终态收口的进度。 */
    private static FaqImportProgress importedProgress() {
        return new FaqImportProgress("task-1", KB, KNOWLEDGE, "processing", 100, 1, 1, 1, 0, 0, 0,
                new ArrayList<>(), null, null, List.of(0), null, 0, 1, null,
                "导入完成", "", 1L, 1L, false, "append", null, null, 0);
    }

    /** 批次完成且带失败条目的进度（触发 CSV 导出路径）。 */
    private static FaqImportProgress importedProgressWithFailures() {
        FaqFailedEntry failed = new FaqFailedEntry(1, "标准问重复", "duplicate", false,
                null, "q2", List.of(), List.of(), List.of("a"), true, false, List.of(), List.of());
        return new FaqImportProgress("task-1", KB, KNOWLEDGE, "processing", 100, 2, 2, 1, 1, 0, 0,
                new ArrayList<>(List.of(failed)), null, null, List.of(0), null, 0, 1, null,
                "导入完成", "", 1L, 1L, false, "append", null, null, 0);
    }

    /** 已发布 completed 的进度（清锁失败场景的存储状态）。 */
    private static FaqImportProgress completedProgress() {
        return new FaqImportProgress("task-1", KB, KNOWLEDGE, "completed", 100, 1, 1, 1, 0, 0, 0,
                new ArrayList<>(), null, null, List.of(), null, 0, 1, null,
                "验证完成", "", 1L, 1L, true, null, null, null, 0);
    }
}
