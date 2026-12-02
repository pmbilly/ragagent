package com.ragagent.knowledge.adapter;

import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.catalog.ChunkFaqReadPort;
import com.ragagent.knowledge.api.chunk.ChunkPageView;
import com.ragagent.knowledge.api.chunk.ChunkRowView;
import com.ragagent.knowledge.api.chunk.ChunkRowViews;
import com.ragagent.knowledge.api.chunk.FaqEntryPageView;
import com.ragagent.knowledge.api.chunk.FaqEntryView;
import com.ragagent.knowledge.dto.faq.FaqEntry;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.service.faq.FaqEntryQueryService;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** {@link ChunkFaqReadPort} 的域侧实现：分块与 FAQ 条目读。 */
@Component
public class ChunkFaqReadAdapter implements ChunkFaqReadPort {

    private final ChunkRepository chunkRepository;
    private final FaqEntryQueryService faqEntryQueryService;

    public ChunkFaqReadAdapter(ChunkRepository chunkRepository,
                               FaqEntryQueryService faqEntryQueryService) {
        this.chunkRepository = chunkRepository;
        this.faqEntryQueryService = faqEntryQueryService;
    }

    @Override
    public ChunkRowView getChunkByIdOnly(String id) {
        return ChunkRowViews.rowView(chunkRepository.getChunkByIdOnly(
                IdCodec.required(id, "chunk_id")));
    }

    @Override
    public List<ChunkRowView> listChunksById(List<String> ids) {
        return ChunkRowViews.rowViews(chunkRepository.listChunksById(parseIds(ids)));
    }

    @Override
    public List<ChunkRowView> listChunkByParentId(String parentId) {
        return ChunkRowViews.rowViews(chunkRepository.listChunkByParentId(
                IdCodec.required(parentId, "parent_chunk_id")));
    }

    @Override
    public List<ChunkRowView> listChunksByParentIDs(List<String> parentIds) {
        return ChunkRowViews.rowViews(chunkRepository.listChunksByParentIDs(parseIds(parentIds)));
    }

    @Override
    public ChunkPageView listPagedChunksByKnowledgeId(long tenantId, String knowledgeId,
            int offset, int limit, List<String> chunkTypes, List<String> tagIds,
            String keyword, String searchField, String sortOrder,
            String knowledgeType, Boolean isEnabled) {
        return ChunkRowViews.pageView(chunkRepository.listPagedChunksByKnowledgeId(tenantId,
                IdCodec.required(knowledgeId, "knowledge_id"),
                offset, limit, chunkTypes, parseIds(tagIds), keyword, searchField, sortOrder,
                knowledgeType, isEnabled));
    }

    @Override
    public FaqEntryPageView listFaqEntries(String kbId, int page, int pageSize,
            List<String> tagUuids, long legacyTagSeqId,
            String keyword, String searchField, String sortOrder, Boolean isEnabled) {
        PageResult<FaqEntry> domain = faqEntryQueryService.listEntries(
                IdCodec.required(kbId, "knowledge_base_id"), page, pageSize, parseIds(tagUuids),
                legacyTagSeqId, keyword, searchField, sortOrder, isEnabled);
        if (domain == null) {
            return null;
        }
        List<FaqEntryView> items = domain.items() == null ? null
                : domain.items().stream().map(ChunkFaqReadAdapter::toFaqEntryView).toList();
        return new FaqEntryPageView(items, domain.page(), domain.pageSize(), domain.total());
    }

    /** 域内 FAQ 条目 dto → 契约视图（字段＝契约面实际用度；null 透传）。 */
    static FaqEntryView toFaqEntryView(FaqEntry e) {
        if (e == null) {
            return null;
        }
        return new FaqEntryView(e.chunkId(), e.knowledgeBaseId(), e.knowledgeId(),
                e.standardQuestion(), e.similarQuestions(), e.answers(), e.createdAt());
    }

    private static List<Long> parseIds(List<String> raw) {
        return raw == null ? List.of() : raw.stream()
                .map(id -> IdCodec.optional(id, "id"))
                .filter(Objects::nonNull)
                .toList();
    }
}
