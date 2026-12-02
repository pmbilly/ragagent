package com.ragagent.knowledge.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.index.KnowledgeIndexCleaner;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.KnowledgeAccessService;
import com.ragagent.knowledge.service.image.ExtractedImageStore;
import com.ragagent.knowledge.storage.TenantFileStorage;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 删除回收用例的验收：
 * 库内失败不碰物理资源、单条/批量共用清单、单项清理失败不阻塞其余项、已删行 no-op。
 */
class KnowledgeRecycleServiceTest {

    private static final long TENANT = 10002L;
    private static final long KB = 901L;
    private static final long DOC = 1001L;
    private static final long DOC2 = 1002L;
    private static final long MISSING = 999_999L;

    private KnowledgeRepository knowledgeRepository;
    private ChunkRepository chunkRepository;
    private TenantFileStorage fileStorage;
    private ExtractedImageStore extractedImageStore;
    private KnowledgeIndexCleaner indexCleaner;
    private KnowledgeAccessService access;
    private KnowledgeRecycleService service;

    @BeforeEach
    void setUp() {
        knowledgeRepository = mock(KnowledgeRepository.class);
        chunkRepository = mock(ChunkRepository.class);
        fileStorage = mock(TenantFileStorage.class);
        extractedImageStore = mock(ExtractedImageStore.class);
        indexCleaner = mock(KnowledgeIndexCleaner.class);
        access = mock(KnowledgeAccessService.class);
        service = new KnowledgeRecycleService(knowledgeRepository, chunkRepository, fileStorage,
                extractedImageStore, indexCleaner, access);
        TenantContext.set(TENANT, null, null, false, "u-1", false);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void recycleOne_softDeletesRowsThenCleansEveryResource() {
        Knowledge k = knowledge(DOC);
        when(access.getKnowledge(DOC)).thenReturn(k);
        when(access.findKb(KB)).thenReturn(kb());

        String taskId = service.recycleOne(IdCodec.format(DOC));

        assertThat(taskId).isNotBlank();
        verify(knowledgeRepository).softDelete(eq(DOC), any(OffsetDateTime.class));
        verify(chunkRepository).softDeleteByKnowledgeId(eq(DOC), any(OffsetDateTime.class));
        verify(fileStorage).delete(TENANT, IdCodec.format(DOC), k.getFilePath());
        verify(extractedImageStore).releaseFor(TENANT, DOC);
        verify(indexCleaner).cleanup(eq(k), any(KnowledgeBase.class));
    }

    @Test
    void recycleOne_whenSecondDbWriteFails_neverTouchesPhysicalResources() {
        Knowledge k = knowledge(DOC);
        when(access.getKnowledge(DOC)).thenReturn(k);
        when(access.findKb(KB)).thenReturn(kb());
        doThrow(new IllegalStateException("db write failed"))
                .when(chunkRepository).softDeleteByKnowledgeId(eq(DOC), any(OffsetDateTime.class));

        assertThatThrownBy(() -> service.recycleOne(IdCodec.format(DOC)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("db write failed");

        verifyNoInteractions(fileStorage, extractedImageStore, indexCleaner);
    }

    @Test
    void recycleBatch_recyclesOnlyLiveRows() {
        Knowledge live = knowledge(DOC);
        Knowledge alreadyDeleted = knowledge(DOC2);
        when(access.findKb(KB)).thenReturn(kb());
        when(knowledgeRepository.findById(DOC)).thenReturn(live);
        when(knowledgeRepository.findById(DOC2)).thenReturn(alreadyDeleted);
        when(knowledgeRepository.softDeleteIfActive(eq(DOC), any(OffsetDateTime.class))).thenReturn(1);
        when(knowledgeRepository.softDeleteIfActive(eq(DOC2), any(OffsetDateTime.class))).thenReturn(0);

        service.recycleBatch(IdCodec.format(KB), List.of(IdCodec.format(DOC), IdCodec.format(DOC2)));

        verify(fileStorage).delete(TENANT, IdCodec.format(DOC), live.getFilePath());
        verify(fileStorage, never()).delete(eq(TENANT), eq(IdCodec.format(DOC2)), anyString());
        verify(indexCleaner).cleanup(eq(live), any(KnowledgeBase.class));
        verify(indexCleaner, never()).cleanup(eq(alreadyDeleted), any(KnowledgeBase.class));
    }

    @Test
    void recycleBatch_skipsUnknownIds() {
        when(access.findKb(KB)).thenReturn(kb());
        when(knowledgeRepository.findById(MISSING)).thenReturn(null);

        service.recycleBatch(IdCodec.format(KB), List.of(IdCodec.format(MISSING)));

        verify(knowledgeRepository, never()).softDeleteIfActive(anyLong(), any(OffsetDateTime.class));
        verifyNoInteractions(fileStorage, extractedImageStore, indexCleaner);
    }

    @Test
    void cleanup_keepsGoingWhenOneResourceFails() {
        Knowledge k = knowledge(DOC);
        when(access.getKnowledge(DOC)).thenReturn(k);
        when(access.findKb(KB)).thenReturn(kb());
        doThrow(new IllegalStateException("disk full"))
                .when(fileStorage).delete(TENANT, IdCodec.format(DOC), k.getFilePath());

        assertThatCode(() -> service.recycleOne(IdCodec.format(DOC))).doesNotThrowAnyException();

        verify(extractedImageStore).releaseFor(TENANT, DOC);
        verify(indexCleaner).cleanup(eq(k), any(KnowledgeBase.class));
    }

    @Test
    void recycleOne_marksDeleteFailedWhenCleanupFails() {
        Knowledge k = knowledge(DOC);
        when(access.getKnowledge(DOC)).thenReturn(k);
        when(access.findKb(KB)).thenReturn(kb());
        doThrow(new IllegalStateException("disk full"))
                .when(fileStorage).delete(TENANT, IdCodec.format(DOC), k.getFilePath());

        service.recycleOne(IdCodec.format(DOC));

        verify(knowledgeRepository).updateStatusColumns(eq(DOC), eq(Knowledge.PARSE_DELETE_FAILED),
                contains("file"), isNull(), any(OffsetDateTime.class));
    }

    @Test
    void retryFailedCleanups_retriesEachAndMarksDeleted() {
        Knowledge k1 = knowledge(DOC);
        Knowledge k2 = knowledge(DOC2);
        when(knowledgeRepository.listCleanupFailedIds(10)).thenReturn(List.of(DOC, DOC2));
        when(knowledgeRepository.findByIdAny(DOC)).thenReturn(k1);
        when(knowledgeRepository.findByIdAny(DOC2)).thenReturn(k2);
        when(access.findKb(KB)).thenReturn(kb());

        int done = service.retryFailedCleanups(10);

        assertThat(done).isEqualTo(2);
        verify(fileStorage).delete(TENANT, IdCodec.format(DOC), k1.getFilePath());
        verify(fileStorage).delete(TENANT, IdCodec.format(DOC2), k2.getFilePath());
        verify(knowledgeRepository).updateStatusColumns(eq(DOC), eq(Knowledge.PARSE_DELETED),
                eq(""), isNull(), any(OffsetDateTime.class));
        verify(knowledgeRepository).updateStatusColumns(eq(DOC2), eq(Knowledge.PARSE_DELETED),
                eq(""), isNull(), any(OffsetDateTime.class));
    }

    @Test
    void retryCleanup_keepsDeleteFailedWhenStillFailing() {
        Knowledge k = knowledge(DOC);
        when(knowledgeRepository.findByIdAny(DOC)).thenReturn(k);
        when(access.findKb(KB)).thenReturn(kb());
        when(indexCleaner.cleanup(any(Knowledge.class), any(KnowledgeBase.class)))
                .thenThrow(new IllegalStateException("engine down"));

        assertThat(service.retryCleanup(IdCodec.format(DOC))).isFalse();

        verify(knowledgeRepository).updateStatusColumns(eq(DOC), eq(Knowledge.PARSE_DELETE_FAILED),
                contains("index"), isNull(), any(OffsetDateTime.class));
        verify(knowledgeRepository, never()).updateStatusColumns(eq(DOC), eq(Knowledge.PARSE_DELETED),
                anyString(), any(), any(OffsetDateTime.class));
    }

    @Test
    void clearKnowledgeBase_softDeletesEveryRowAndCleansEach() {
        Knowledge a = knowledge(DOC);
        Knowledge b = knowledge(DOC2);
        when(access.findKb(KB)).thenReturn(kb());
        when(knowledgeRepository.listByTenantAndKb(TENANT, KB)).thenReturn(List.of(a, b));

        int count = service.clearKnowledgeBase(IdCodec.format(KB));

        assertThat(count).isEqualTo(2);
        verify(knowledgeRepository).setParseStatusDeleting(eq(List.of(DOC, DOC2)), any(OffsetDateTime.class));
        verify(knowledgeRepository).softDelete(eq(DOC), any(OffsetDateTime.class));
        verify(knowledgeRepository).softDelete(eq(DOC2), any(OffsetDateTime.class));
        verify(chunkRepository).softDeleteByKnowledgeId(eq(DOC), any(OffsetDateTime.class));
        verify(chunkRepository).softDeleteByKnowledgeId(eq(DOC2), any(OffsetDateTime.class));
        verify(fileStorage).delete(TENANT, IdCodec.format(DOC), a.getFilePath());
        verify(fileStorage).delete(TENANT, IdCodec.format(DOC2), b.getFilePath());
        verify(indexCleaner).cleanup(eq(a), any(KnowledgeBase.class));
        verify(indexCleaner).cleanup(eq(b), any(KnowledgeBase.class));
    }

    @Test
    void clearKnowledgeBase_emptyBase_reportsZeroAndTouchesNothing() {
        when(access.findKb(KB)).thenReturn(kb());
        when(knowledgeRepository.listByTenantAndKb(TENANT, KB)).thenReturn(List.of());

        assertThat(service.clearKnowledgeBase(IdCodec.format(KB))).isZero();

        verifyNoInteractions(fileStorage, extractedImageStore, indexCleaner);
    }

    private static Knowledge knowledge(long id) {
        Knowledge k = new Knowledge();
        k.setId(id);
        k.setTenantId(TENANT);
        k.setKnowledgeBaseId(KB);
        k.setFilePath("local://" + TENANT + "/knowledge/" + id + "/doc.md");
        return k;
    }

    private static KnowledgeBase kb() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(KB);
        kb.setTenantId(TENANT);
        kb.setType("document");
        return kb;
    }
}
