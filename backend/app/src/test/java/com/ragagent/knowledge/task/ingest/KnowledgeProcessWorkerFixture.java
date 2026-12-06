package com.ragagent.knowledge.task.ingest;

import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.knowledge.api.WikiIngestPort;
import com.ragagent.knowledge.api.WikiKnowledgeFinalizer;
import com.ragagent.knowledge.client.DocReaderClient;
import com.ragagent.knowledge.config.KnowledgeOcrProperties;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.index.ChunkVectorIndexer;
import com.ragagent.knowledge.index.KnowledgeVectorWrites;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.image.ExtractedImageStore;
import com.ragagent.knowledge.storage.TenantFileStorage;
import com.ragagent.knowledge.task.queue.ChunkExtractTaskQueue;
import com.ragagent.knowledge.task.queue.QuestionGenerationTaskQueue;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.retrieval.api.RetrieveGraphRepository;
import com.ragagent.retrieval.api.VectorIndexStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 测试装配：按生产 wiring 的顺序造阶段集合，避免各测试重复堆 20 个参数。
 */
final class KnowledgeProcessWorkerFixture {

    private KnowledgeProcessWorkerFixture() {
    }

    static KnowledgeProcessWorker worker(KnowledgeRepository knowledgeRepository,
            IngestStateMachine stateMachine,
            KnowledgeBaseRepository kbRepository,
            ChunkRepository chunkRepository,
            TenantFileStorage fileStorage,
            ExtractedImageStore extractedImageStore,
            DocReaderClient docReader,
            KnowledgeOcrProperties ocrProperties,
            VectorIndexStore vectorStore,
            ModelCatalogReader modelCatalog,
            KnowledgeVectorWrites vectorWrites,
            ChunkVectorIndexer chunkVectorIndexer,
            ModelRuntime modelRuntime,
            ApplicationEventPublisher eventPublisher,
            SpanRecorder spanTracker,
            RetrieveGraphRepository graphRepository,
            ObjectProvider<WikiIngestPort> wikiIngestService,
            ObjectProvider<WikiKnowledgeFinalizer> wikiFinalizer,
            ObjectProvider<ChunkExtractTaskQueue> chunkQueue,
            ObjectProvider<QuestionGenerationTaskQueue> questionQueue) {
        KnowledgeTextExtractor textExtractor = new KnowledgeTextExtractor(
                fileStorage, extractedImageStore, docReader, kbRepository,
                new KnowledgeImageOcr(fileStorage, ocrProperties, spanTracker), null, spanTracker);
        KnowledgeIngestPipeline pipeline = new KnowledgeIngestPipeline(
                textExtractor,
                new KnowledgeChunkWriter(chunkRepository, spanTracker),
                new KnowledgeIndexStage(chunkRepository, extractedImageStore, vectorStore,
                        modelCatalog, vectorWrites, chunkVectorIndexer, modelRuntime,
                        graphRepository, spanTracker),
                new KnowledgeFinalizingStage(knowledgeRepository, stateMachine,
                        kbRepository, chunkRepository, eventPublisher, spanTracker,
                        wikiIngestService, wikiFinalizer, chunkQueue, questionQueue));
        return new KnowledgeProcessWorker(knowledgeRepository, stateMachine,
                kbRepository, spanTracker, pipeline, ErrorHandlerTestFixtures.renderer());
    }
}
