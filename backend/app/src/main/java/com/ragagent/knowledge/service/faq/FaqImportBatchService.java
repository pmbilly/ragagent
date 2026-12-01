package com.ragagent.knowledge.service.faq;

import com.ragagent.knowledge.api.faq.FaqChunkMetadata;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.domain.access.FaqGuard;
import com.ragagent.knowledge.dto.faq.FaqEntryPayload;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import com.ragagent.knowledge.dto.faq.FaqSuccessEntry;
import com.ragagent.knowledge.repository.FaqChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.support.FaqImportTaskStore;
import com.ragagent.modelruntime.api.ModelRowView;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * FAQ 导入批次写入簇：分批 sanitize/tag resolve、建 chunk、索引、成功条目收集与进度回报。
 *
 * <p>失败条目 CSV 在 {@link FaqImportFailureCsvExporter}、结果落库在
 * {@link FaqImportResultWriter}、终态收尾编排在 {@link FaqImportFinalizeService}；
 * 批次内失败经 {@link FaqImportBatchFailure} 向上交还最新进度。</p>
 */
@Component
final class FaqImportBatchService {

    private static final Logger log = LoggerFactory.getLogger(FaqImportBatchService.class);

    static final int FAQ_IMPORT_BATCH_SIZE = 50;

    private final FaqChunkCodec faqChunkCodec;
    private final FaqChunkRepository faqChunkRepository;
    private final FaqGuard faqGuard;
    private final FaqIndexWriter faqIndexWriter;
    private final FaqImportTaskStore taskStore;
    /** 成功条目的 tag seqId/name 查询（批量写入循环内）。 */
    private final KnowledgeTagRepository tagRepository;

    FaqImportBatchService(FaqChunkCodec faqChunkCodec,
                          FaqChunkRepository faqChunkRepository,
                          FaqGuard faqGuard,
                          FaqIndexWriter faqIndexWriter,
                          FaqImportTaskStore taskStore,
                          KnowledgeTagRepository tagRepository) {
        this.faqChunkCodec = faqChunkCodec;
        this.faqChunkRepository = faqChunkRepository;
        this.faqGuard = faqGuard;
        this.faqIndexWriter = faqIndexWriter;
        this.taskStore = taskStore;
        this.tagRepository = tagRepository;
    }

    /**
     * 导入执行循环：按 faqImportBatchSize(50) 分批 → 逐条 sanitize/resolveTagId/建 chunk →
     * {@code faqIndexWriter.createChunks} → {@code faqIndexWriter.indexFAQChunks}
     * （adjustStorage=true）→ status=2 → 收集成功条目 → 进度落库；
     * 返回最终进度，终态收口由执行服务完成。
     */
    FaqImportProgress executeImportBatches(FaqImportJob job, KnowledgeBase kb, Knowledge faqKnowledge,
                                           ModelRowView embeddingModel, FaqImportProgress progress) {
        List<Integer> valid = progress.validEntryIndices();
        int totalEntries = progress.total();
        int skippedCount = progress.skippedCount();
        int actualProcessed = skippedCount + progress.mergedCount();
        String indexMode = faqChunkCodec.faqIndexMode(kb);
        List<FaqSuccessEntry> successEntries = progress.successEntries() == null
                ? new ArrayList<>() : new ArrayList<>(progress.successEntries());

        for (int i = 0; i < valid.size(); i += FAQ_IMPORT_BATCH_SIZE) {
            int end = Math.min(i + FAQ_IMPORT_BATCH_SIZE, valid.size());
            List<Chunk> chunks = new ArrayList<>(end - i);
            for (int k = i; k < end; k++) {
                int entryIdx = valid.get(k); // dry-run 校验给出的原始条目下标
                FaqEntryPayload entry = job.entries().get(entryIdx);
                FaqChunkMetadata meta;
                try {
                    meta = faqGuard.sanitizeFAQEntryPayload(entry);
                } catch (RuntimeException e) {
                    throw new FaqImportBatchFailure(progress,
                            "FAQ import failed: failed to sanitize entry at index " + entryIdx
                                    + ": " + e.getMessage());
                }
                String tagId;
                try {
                    tagId = faqGuard.resolveTagId(job.kbId(), entry);
                } catch (RuntimeException e) {
                    throw new FaqImportBatchFailure(progress,
                            "FAQ import failed: failed to resolve tag for entry at index " + entryIdx
                                    + ": " + e.getMessage());
                }
                boolean isEnabled = entry.enabled() == null || entry.enabled();
                Chunk chunk = new Chunk();
                chunk.setId(UUID.randomUUID().toString());
                chunk.setTenantId(job.tenantId());
                chunk.setKnowledgeId(faqKnowledge.getId());
                chunk.setKnowledgeBaseId(kb.getId());
                chunk.setContent(faqChunkCodec.buildFAQChunkContent(meta, indexMode));
                chunk.setIsEnabled(isEnabled);
                chunk.setChunkType("faq");
                chunk.setTagId(tagId);
                chunk.setStatus(1); // stored
                if (entry.id() != null && entry.id() > 0) {
                    chunk.setSeqId(entry.id());
                }
                faqChunkCodec.setFaqMetadata(chunk, meta);
                // 导入建的 chunk 不设 Flags（推荐位零值）
                chunk.setCreatedAt(OffsetDateTime.now());
                chunk.setUpdatedAt(chunk.getCreatedAt());
                chunks.add(chunk);
            }
            try {
                faqIndexWriter.createChunks(chunks);
            } catch (RuntimeException e) {
                throw new FaqImportBatchFailure(progress,
                        "FAQ import failed: failed to create chunks: " + e.getMessage());
            }
            try {
                faqIndexWriter.indexFAQChunks(kb, faqKnowledge, chunks, embeddingModel, true);
            } catch (RuntimeException e) {
                throw new FaqImportBatchFailure(progress,
                        "FAQ import failed: failed to index chunks: " + e.getMessage());
            }
            for (Chunk chunk : chunks) {
                chunk.setStatus(2); // indexed
            }
            try {
                faqChunkRepository.updateChunks(chunks);
            } catch (RuntimeException e) {
                throw new FaqImportBatchFailure(progress,
                        "FAQ import failed: failed to update chunks status: " + e.getMessage());
            }

            // 收集成功条目
            for (int k = 0; k < chunks.size(); k++) {
                Chunk chunk = chunks.get(k);
                FaqChunkMetadata meta = faqChunkCodec.sanitizedFaqMetadata(chunk);
                String standardQ = meta == null || meta.standardQuestion == null
                        ? "" : meta.standardQuestion;
                long tagId = 0;
                String tagName = "";
                if (chunk.getTagId() != null && !chunk.getTagId().isEmpty()) {
                    KnowledgeTag tag = tagRepository
                            .listTagsByIds(job.tenantId(), List.of(chunk.getTagId()))
                            .stream().findFirst().orElse(null);
                    if (tag != null) {
                        tagId = tag.getSeqId();
                        tagName = tag.getName();
                    }
                }
                successEntries.add(new FaqSuccessEntry(valid.get(k),
                        chunk.getSeqId() == null ? 0 : chunk.getSeqId(), tagId, tagName, standardQ));
            }

            actualProcessed += end - i;
            int prog = totalEntries == 0 ? 0 : (int) ((double) actualProcessed / totalEntries * 100);
            progress = FaqImportProgresses.withStatus(progress, "processing", prog, actualProcessed);
            progress = FaqImportProgresses.withMessage(progress,
                    "正在处理第 " + actualProcessed + "/" + totalEntries + " 条");
            progress = FaqImportProgresses.withSuccessEntries(progress, successEntries);
            taskStore.saveProgress(progress);
        }

        progress = FaqImportProgresses.withSuccessEntries(progress, successEntries);
        taskStore.saveProgress(progress);
        log.info("FAQ import task {}: all batches completed, processed: {}", job.taskId(), actualProcessed);
        return progress;
    }

}
