package com.ragagent.knowledge.repository;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.kb.SuggestedQuestionQueryPort;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.mapper.ChunkMapper;
import com.ragagent.knowledge.mapper.KnowledgeTagMapper;
import com.ragagent.knowledge.mapper.row.QuestionCandidateRow;
import com.ragagent.knowledge.mapper.row.TagIdentityRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * {@link SuggestedQuestionQueryPort} 的 knowledge 实现：推荐问题所需的 chunk/KB/tag 查询。
 *
 * <p>只搬属主域语句：SQL 与旧 AgentQuestionMapper 逐字等价（含动态 OR、随机池与
 * 显式租户谓词）。ID 在端口边界用十进制字符串，进 Mapper 前经 {@code IdCodec} 转 long。</p>
 */
@Component
public class SuggestedQuestionQueryAdapter implements SuggestedQuestionQueryPort {

    private final ChunkMapper chunkMapper;
    private final KnowledgeTagMapper tagMapper;
    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public SuggestedQuestionQueryAdapter(ChunkMapper chunkMapper, KnowledgeTagMapper tagMapper,
            KnowledgeBaseRepository knowledgeBaseRepository) {
        this.chunkMapper = chunkMapper;
        this.tagMapper = tagMapper;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    @Override
    public List<QuestionCandidate> listRecommendedFaqChunks(QuestionScope scope, int limit) {
        List<Long> kbs = toLongIds(scope.kbIds());
        List<Long> knowledgeIds = toLongIds(scope.knowledgeIds());
        List<Long> tags = toLongIds(scope.tagIds());
        List<QuestionCandidateRow> rows = chunkMapper.listRecommendedFaqChunks(
                scope.tenantId(), kbs, !kbs.isEmpty(), knowledgeIds, !knowledgeIds.isEmpty(),
                tags, !tags.isEmpty(), limit);
        return toCandidates(rows);
    }

    @Override
    public List<QuestionCandidate> listRecentDocumentChunksWithQuestions(QuestionScope scope, int limit) {
        List<Long> kbs = toLongIds(scope.kbIds());
        List<Long> knowledgeIds = toLongIds(scope.knowledgeIds());
        List<QuestionCandidateRow> rows = chunkMapper.listRecentDocumentChunksWithQuestions(
                scope.tenantId(), kbs, !kbs.isEmpty(), knowledgeIds, !knowledgeIds.isEmpty(), limit);
        return toCandidates(rows);
    }

    @Override
    public List<KnowledgeBaseRef> findKnowledgeBases(List<String> kbIds) {
        List<Long> ids = toLongIds(kbIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, KnowledgeBase> byId = new LinkedHashMap<>();
        for (KnowledgeBase kb : knowledgeBaseRepository.findByIds(ids)) {
            byId.put(kb.getId(), kb);
        }
        List<KnowledgeBaseRef> out = new ArrayList<>();
        for (Long id : ids) {
            KnowledgeBase kb = byId.get(id);
            if (kb != null) {
                out.add(new KnowledgeBaseRef(IdCodec.format(kb.getId()), kb.getTenantId()));
            }
        }
        return out;
    }

    @Override
    public List<TagRef> findTags(long tenantId, List<String> tagIds) {
        List<Long> ids = toLongIds(tagIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        List<TagRef> out = new ArrayList<>();
        for (TagIdentityRow row : tagMapper.findTagsByIds(tenantId, ids)) {
            out.add(new TagRef(IdCodec.format(row.getId()), IdCodec.format(row.getKnowledgeBaseId())));
        }
        return out;
    }

    @Override
    public List<String> listKnowledgeIdsByTagIds(long tenantId, String knowledgeBaseId,
            List<String> tagIds) {
        List<Long> ids = toLongIds(tagIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        long kbId = IdCodec.required(knowledgeBaseId, "knowledge_base_id");
        List<String> out = new ArrayList<>();
        for (Long id : tagMapper.listKnowledgeIdsByTagIdsForTenant(tenantId, kbId, ids)) {
            out.add(IdCodec.format(id));
        }
        return out;
    }

    private static List<QuestionCandidate> toCandidates(List<QuestionCandidateRow> rows) {
        List<QuestionCandidate> out = new ArrayList<>(rows.size());
        for (QuestionCandidateRow row : rows) {
            out.add(new QuestionCandidate(row.getMetadata(),
                    IdCodec.format(row.getKnowledgeId()), IdCodec.format(row.getKnowledgeBaseId())));
        }
        return out;
    }

    /** 上层允许空串/非法 id（静默跳过）；与旧 repository 的 optional 口径一致。 */
    private static List<Long> toLongIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Long> out = new ArrayList<>(ids.size());
        for (String id : ids) {
            Long value = IdCodec.optional(id, "id");
            if (value != null) {
                out.add(value);
            }
        }
        return out;
    }
}
