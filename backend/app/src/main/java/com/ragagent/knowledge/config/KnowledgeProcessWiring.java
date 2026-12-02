package com.ragagent.knowledge.config;

import com.ragagent.knowledge.api.WikiIngestPort;
import com.ragagent.knowledge.api.WikiKnowledgeFinalizer;
import com.ragagent.knowledge.client.DocReaderClient;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.index.ChunkVectorIndexer;
import com.ragagent.knowledge.index.KnowledgeVectorWrites;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.service.image.ExtractedImageStore;
import com.ragagent.knowledge.storage.TenantFileStorage;
import com.ragagent.knowledge.task.ingest.FfmpegMedia;
import com.ragagent.knowledge.task.ingest.IngestStateMachine;
import com.ragagent.knowledge.task.ingest.KnowledgeChunkWriter;
import com.ragagent.knowledge.task.ingest.KnowledgeFinalizingStage;
import com.ragagent.knowledge.task.ingest.KnowledgeImageOcr;
import com.ragagent.knowledge.task.ingest.KnowledgeIndexStage;
import com.ragagent.knowledge.task.ingest.KnowledgeIngestPipeline;
import com.ragagent.knowledge.task.ingest.KnowledgeMediaTranscriber;
import com.ragagent.knowledge.task.ingest.KnowledgeTextExtractor;
import com.ragagent.knowledge.task.ingest.MediaPipelineDeps;
import com.ragagent.knowledge.task.queue.ChunkExtractTaskQueue;
import com.ragagent.knowledge.task.queue.QuestionGenerationTaskQueue;
import com.ragagent.modelruntime.api.AsrTranscriber;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.retrieval.api.RetrieveGraphRepository;
import com.ragagent.retrieval.api.VectorIndexStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 入库主链路的阶段装配：把 20 个依赖收在装配层，Worker 只接收阶段集合。
 */
@Configuration
public class KnowledgeProcessWiring {

    @Bean
    public KnowledgeIngestPipeline knowledgeIngestPipeline(
            KnowledgeRepository knowledgeRepository,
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
            ModelRuntime modelRuntimeAssembler,
            ApplicationEventPublisher eventPublisher,
            SpanRecorder spanTracker,
            RetrieveGraphRepository graphRepository,
            ObjectProvider<WikiIngestPort> wikiIngestService,
            ObjectProvider<WikiKnowledgeFinalizer> wikiKnowledgeFinalizer,
            ObjectProvider<ChunkExtractTaskQueue> chunkExtractQueue,
            ObjectProvider<QuestionGenerationTaskQueue> questionGenerationQueue,
            AsrTranscriber asrTranscriber,
            @Value("${knowledge.media.max-duration-seconds:600}") int mediaMaxDurationSeconds,
            @Value("${knowledge.media.ffmpeg-path:ffmpeg}") String ffmpegPath,
            @Value("${knowledge.media.ffprobe-path:ffprobe}") String ffprobePath) {
        KnowledgeTextExtractor textExtractor = new KnowledgeTextExtractor(
                fileStorage, extractedImageStore, docReader, kbRepository,
                new KnowledgeImageOcr(fileStorage, ocrProperties, spanTracker),
                new KnowledgeMediaTranscriber(extractedImageStore,
                        new MediaPipelineDeps(modelCatalog, modelRuntimeAssembler, asrTranscriber,
                                kbRepository, knowledgeRepository,
                                new FfmpegMedia(ffmpegPath, ffprobePath), mediaMaxDurationSeconds)),
                spanTracker);
        KnowledgeChunkWriter chunkWriter = new KnowledgeChunkWriter(chunkRepository, spanTracker);
        KnowledgeIndexStage indexStage = new KnowledgeIndexStage(
                chunkRepository, extractedImageStore, vectorStore, modelCatalog, vectorWrites,
                chunkVectorIndexer, modelRuntimeAssembler, graphRepository, spanTracker);
        KnowledgeFinalizingStage finalizingStage = new KnowledgeFinalizingStage(
                knowledgeRepository, stateMachine, kbRepository, chunkRepository,
                eventPublisher, spanTracker,
                wikiIngestService, wikiKnowledgeFinalizer, chunkExtractQueue, questionGenerationQueue);
        return new KnowledgeIngestPipeline(textExtractor, chunkWriter, indexStage, finalizingStage);
    }
}
