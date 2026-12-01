package com.ragagent.knowledge.service.faq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.access.FaqGuard;
import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.support.FaqImportTaskStore;
import com.ragagent.modelruntime.api.ModelRowView;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 导入执行面：dry-run 不写库、批次失败落 failed 终态并释放 running 锁。 */
class FaqImportExecutionServiceTest {

    private static final long TENANT = 10002L;
    private static final String KB = "kb-1";
    private static final String KNOWLEDGE = "k-faq";

    private FaqGuard faqGuard;
    private KnowledgeRepository knowledgeRepository;
    private FaqImportValidator validator;
    private FaqImportBatchService batchService;
    private FaqImportTaskStore taskStore;
    private FaqIndexWriter faqIndexWriter;
    private KnowledgeTagRepository tagRepository;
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
        execution = new FaqImportExecutionService(faqGuard, knowledgeRepository, validator,
                batchService, taskStore, faqIndexWriter, tagRepository);
    }

    @Test
    @DisplayName("dry-run：只校验并 completed，不写导入结果、不进入批次")
    void dryRunDoesNotPersistImportResult() {
        when(faqGuard.validateFAQKnowledgeBase(KB)).thenReturn(kb());
        when(knowledgeRepository.findById(KNOWLEDGE)).thenReturn(faqKnowledge());
        when(validator.validateAppendMode(anyLong(), anyString(), any(), any()))
                .thenReturn(List.of());
        when(taskStore.getProgress("task-1")).thenReturn(pendingProgress());

        execution.processImport(job(true));

        verify(batchService, never()).executeImportBatches(any(), any(), any(), any(), any());
        verify(batchService, never()).saveImportResultToDatabase(any(), any(), anyInt());
        ArgumentCaptor<FaqImportProgress> saved = ArgumentCaptor.forClass(FaqImportProgress.class);
        verify(taskStore, org.mockito.Mockito.atLeastOnce()).saveProgress(saved.capture());
        assertThat(saved.getAllValues()).last()
                .extracting(FaqImportProgress::status).isEqualTo("completed");
        verify(taskStore).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
    }

    @Test
    @DisplayName("批次失败：落 failed 终态并释放 running 锁，不静默成功")
    void batchFailureMarksTaskFailed() {
        when(faqGuard.validateFAQKnowledgeBase(KB)).thenReturn(kb());
        when(knowledgeRepository.findById(KNOWLEDGE)).thenReturn(faqKnowledge());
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
        verify(taskStore).clearRunningInfoIfMatches(KB, "task-1", "instance-1", 1L);
        verify(batchService, never()).saveImportResultToDatabase(any(), any(), anyInt());
    }

    private static FaqImportJob job(boolean dryRun) {
        FaqEntryPayload entry = new FaqEntryPayload(0L, "q", List.of(), List.of(),
                List.of("a"), null, 0, "", true, false);
        return new FaqImportJob(TENANT, "task-1", KB, KNOWLEDGE, "append", dryRun,
                1L, "instance-1", List.of(entry));
    }

    private static KnowledgeBase kb() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(KB);
        kb.setTenantId(TENANT);
        kb.setType("faq");
        return kb;
    }

    private static Knowledge faqKnowledge() {
        Knowledge k = new Knowledge();
        k.setId(KNOWLEDGE);
        k.setTenantId(TENANT);
        k.setKnowledgeBaseId(KB);
        k.setType("faq");
        return k;
    }

    private static FaqImportProgress pendingProgress() {
        return new FaqImportProgress("task-1", KB, KNOWLEDGE, "pending", 0, 1, 0, 0, 0, 0, 0,
                new ArrayList<>(), null, null, null, null, 0, 0, null, "", "", 1L, 1L,
                false, null, null, null, 0);
    }
}
