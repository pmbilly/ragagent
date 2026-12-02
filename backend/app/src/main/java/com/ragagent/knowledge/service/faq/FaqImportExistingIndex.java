package com.ragagent.knowledge.service.faq;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.faq.FaqChunkMetadata;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.repository.FaqChunkRepository;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 现有 FAQ chunk 索引（append 校验的冲突判定与 merge 后校验共用）：
 * 一次加载构建「标准问 → chunk」「问题（标准+相似）→ chunkId」「chunk → 问题集」
 * 「chunk → 标准问」四张索引。
 */
@Component
final class FaqImportExistingIndex {

    private final FaqChunkCodec faqChunkCodec;
    private final FaqChunkRepository faqChunkRepository;

    FaqImportExistingIndex(FaqChunkCodec faqChunkCodec,
                           FaqChunkRepository faqChunkRepository) {
        this.faqChunkCodec = faqChunkCodec;
        this.faqChunkRepository = faqChunkRepository;
    }

    /** 四张索引（只读快照）。 */
    record Index(
            Map<String, Chunk> stdQToChunk,
            Map<String, String> questionToChunkId,
            Map<String, Set<String>> chunkQuestions,
            Map<String, String> chunkIdToStdQ) {
    }

    Index load(String kbId) {
        List<Chunk> existingChunks = faqChunkRepository
                .listAllFAQChunksWithMetadataByKnowledgeBaseId(
                        IdCodec.required(kbId, "knowledge_base_id"));
        Map<String, Chunk> stdQToChunk = new LinkedHashMap<>();
        Map<String, String> questionToChunkId = new LinkedHashMap<>();
        Map<String, Set<String>> chunkQuestions = new LinkedHashMap<>();
        Map<String, String> chunkIdToStdQ = new LinkedHashMap<>();
        for (Chunk chunk : existingChunks) {
            FaqChunkMetadata meta = faqChunkCodec.sanitizedFaqMetadata(chunk);
            if (meta == null) {
                continue;
            }
            Set<String> questions = new LinkedHashSet<>();
            if (!meta.standardQuestion.isEmpty()) {
                stdQToChunk.put(meta.standardQuestion, chunk);
                questionToChunkId.put(meta.standardQuestion, IdCodec.format(chunk.getId()));
                questions.add(meta.standardQuestion);
            }
            if (meta.similarQuestions != null) {
                for (String q : meta.similarQuestions) {
                    if (!q.isEmpty()) {
                        questionToChunkId.put(q, IdCodec.format(chunk.getId()));
                        questions.add(q);
                    }
                }
            }
            chunkQuestions.put(IdCodec.format(chunk.getId()), questions);
            chunkIdToStdQ.put(IdCodec.format(chunk.getId()), meta.standardQuestion);
        }
        return new Index(stdQToChunk, questionToChunkId, chunkQuestions, chunkIdToStdQ);
    }
}
