package com.ragagent.agentmanagement.repository;

import com.ragagent.agentmanagement.mapper.AgentQuestionMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/** Agent 推荐问题只读仓储（跨表随机取样与标签/知识库解析）。 */
@Repository
public class AgentQuestionRepository {

    private final AgentQuestionMapper mapper;

    public AgentQuestionRepository(AgentQuestionMapper mapper) {
        this.mapper = mapper;
    }

    public List<QuestionCandidateRow> listRecommendedFaqChunks(long tenantId, List<String> kbIds,
            boolean hasKb, List<String> knowledgeIds, boolean hasKnowledge,
            List<String> tagIds, boolean hasTag, int limit) {
        return toCandidateRows(mapper.listRecommendedFaqChunks(tenantId, kbIds, hasKb, knowledgeIds,
                hasKnowledge, tagIds, hasTag, limit));
    }

    public List<QuestionCandidateRow> listRecentDocumentChunksWithQuestions(long tenantId,
            List<String> kbIds, boolean hasKb, List<String> knowledgeIds, boolean hasKnowledge,
            int limit) {
        return toCandidateRows(mapper.listRecentDocumentChunksWithQuestions(tenantId, kbIds, hasKb,
                knowledgeIds, hasKnowledge, limit));
    }

    /** 推荐候选行（两条推荐查询的显式形状；metadata 仍是原 JSON 字符串）。 */
    public record QuestionCandidateRow(String metadata, String knowledgeId, String knowledgeBaseId) {}

    private static List<QuestionCandidateRow> toCandidateRows(List<Map<String, Object>> rows) {
        List<QuestionCandidateRow> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            out.add(new QuestionCandidateRow((String) row.get("metadata"),
                    (String) row.get("knowledgeId"), (String) row.get("knowledgeBaseId")));
        }
        return out;
    }

    public List<Map<String, Object>> findKbs(List<String> ids) {
        return mapper.findKbs(ids);
    }

    public List<Map<String, Object>> findTags(long tenantId, List<String> ids) {
        return mapper.findTags(tenantId, ids);
    }

    public List<String> listKnowledgeIdsByTagIds(long tenantId, String kbId, List<String> tagIds) {
        return mapper.listKnowledgeIdsByTagIds(tenantId, kbId, tagIds);
    }
}
