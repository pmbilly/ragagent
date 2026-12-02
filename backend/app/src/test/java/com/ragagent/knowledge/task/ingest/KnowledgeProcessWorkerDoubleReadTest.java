package com.ragagent.knowledge.task.ingest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.client.DocReaderClient;
import com.ragagent.knowledge.config.KnowledgeOcrProperties;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.index.ChunkVectorIndexer;
import com.ragagent.knowledge.index.KnowledgeVectorWrites;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.IngestStateRepository;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.image.ExtractedImageStore;
import com.ragagent.knowledge.storage.TenantFileStorage;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.retrieval.api.RetrieveGraphRepository;
import com.ragagent.retrieval.api.VectorIndexStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

/**
 * N6-A 双读窗口的受控回归：Worker 先 {@code findByIdAny} 取快照 k，再由
 * {@code stateMachine.isAborted} 二次读取。用可控仓储让三次读取返回不同值，
 * 钉住三类窗口的语义结论：
 *
 * <ol>
 *   <li><b>存在→消失</b>：二次读见缺失 → 安全中止（比旧版单次判空更严格，取消/删除立即生效）；</li>
 *   <li><b>旧代次快照→二代次行</b>：worker 持旧行继续，但终态写入经代次 CAS
 *       （{@code failIfProcessing} 按 parseAttempt）→ 0 行 no-op，终态不被旧代次改写——
 *       代次安全不依赖双读；</li>
 *   <li><b>首读缺失→二次读见重建行</b>：旧实现会对 null 快照继续派生（NPE → 虚假失败收口）；
 *       修复后按 null 快照直接中止，不再产生无主的失败记录。</li>
 * </ol>
 */
class KnowledgeProcessWorkerDoubleReadTest {

    private static final long KID = 900001L;
    private static final long KB = 2001L;
    private static final long TENANT = 10002L;

    private KnowledgeRepository knowledgeRepository;
    private IngestStateRepository stateRepository;
    private KnowledgeBaseRepository kbRepository;
    private KnowledgeProcessWorker worker;

    @BeforeEach
    void setUp() {
        knowledgeRepository = mock(KnowledgeRepository.class);
        stateRepository = mock(IngestStateRepository.class);
        kbRepository = mock(KnowledgeBaseRepository.class);
        worker = KnowledgeProcessWorkerFixture.worker(
                knowledgeRepository,
                new IngestStateMachine(knowledgeRepository, stateRepository),
                kbRepository,
                mock(ChunkRepository.class),
                mock(TenantFileStorage.class),
                mock(ExtractedImageStore.class),
                mock(DocReaderClient.class),
                new KnowledgeOcrProperties("", 30, 60, 1, null),
                mock(VectorIndexStore.class),
                mock(ModelCatalogReader.class),
                mock(KnowledgeVectorWrites.class),
                mock(ChunkVectorIndexer.class),
                mock(ModelRuntime.class),
                mock(ApplicationEventPublisher.class),
                mock(SpanRecorder.class),
                mock(RetrieveGraphRepository.class),
                mock(ObjectProvider.class),
                mock(ObjectProvider.class),
                mock(ObjectProvider.class),
                mock(ObjectProvider.class));
    }

    @Test
    @DisplayName("存在→消失：二次读见缺失 → 安全中止，不派生任何阶段")
    void missingRowOnSecondReadAborts() {
        when(stateRepository.casPendingToProcessing(eq(KID), eq(5L), any())).thenReturn(1);
        when(knowledgeRepository.findByIdAny(KID)).thenReturn(row(5, "pending"), null, null);

        worker.process(IdCodec.format(KID), null, TENANT);

        verify(kbRepository, never()).findByIdAny(anyLong());
        verify(stateRepository, never()).failIfProcessing(anyLong(), anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("旧代次快照→二代次：继续用旧行，但失败写入按旧代次 CAS → 0 行不改终态")
    void staleSnapshotContinuesButTerminalWriteIsGenerationGuarded() {
        Knowledge stale = row(5, "processing");
        Knowledge next = row(6, "pending");
        when(stateRepository.casPendingToProcessing(eq(KID), eq(5L), any())).thenReturn(1);
        when(knowledgeRepository.findByIdAny(KID)).thenReturn(stale, stale, next);
        // kb 缺失 → 进入失败收口路径（只观察 CAS 的入参代次与结果）
        when(kbRepository.findByIdAny(KB)).thenReturn(null);

        worker.process(IdCodec.format(KID), null, TENANT);

        verify(kbRepository).findByIdAny(KB);
        verify(stateRepository).failIfProcessing(eq(KID), eq(5L),
                contains("knowledge base not found"), any());
        verify(stateRepository, never()).completeIfOwned(anyLong(), anyLong(), anyBoolean(), any());
    }

    @Test
    @DisplayName("首读缺失→二次读见重建行：null 快照直接中止，不产生无主失败收口")
    void nullSnapshotOnSecondReadAbortsWithoutSpuriousFailure() {
        Knowledge stale = row(5, "processing");
        Knowledge recreated = row(6, "pending");
        when(stateRepository.casPendingToProcessing(eq(KID), eq(5L), any())).thenReturn(1);
        when(knowledgeRepository.findByIdAny(KID)).thenReturn(stale, null, recreated);

        worker.process(IdCodec.format(KID), null, TENANT);

        verify(kbRepository, never()).findByIdAny(anyLong());
        verify(stateRepository, never()).failIfProcessing(anyLong(), anyLong(), anyString(), any());
    }

    private static Knowledge row(long parseAttempt, String parseStatus) {
        Knowledge row = new Knowledge();
        row.setId(KID);
        row.setTenantId(TENANT);
        row.setKnowledgeBaseId(KB);
        row.setParseAttempt(parseAttempt);
        row.setParseStatus(parseStatus);
        return row;
    }
}
