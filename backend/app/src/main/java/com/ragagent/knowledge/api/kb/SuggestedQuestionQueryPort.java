package com.ragagent.knowledge.api.kb;

import java.util.List;

/**
 * 推荐问题的知识侧查询端口（agentmanagement 消费）。
 *
 * <p>这些查询的物理表都属于 knowledge（chunks / knowledge_bases / knowledge_tags /
 * knowledges），原先由 agentmanagement 的 Mapper 跨域直查。端口只暴露 Condition 与专用
 * Projection，agentmanagement 不再持有 knowledge 表 Mapper。</p>
 *
 * <p>ID 在端口边界统一用十进制字符串（HTTP/API 口径）；实现内部用 {@code IdCodec} 解析。</p>
 */
public interface SuggestedQuestionQueryPort {

    /** 推荐候选范围；空列表表示该维度不参与过滤（等价旧 {@code hasXxx=false}）。 */
    record QuestionScope(long tenantId, List<String> kbIds, List<String> knowledgeIds,
                         List<String> tagIds) {
        public QuestionScope {
            kbIds = List.copyOf(kbIds);
            knowledgeIds = List.copyOf(knowledgeIds);
            tagIds = List.copyOf(tagIds);
        }
    }

    /** 候选 chunk：知识 id、知识库 id 与原始 metadata JSON 文本。 */
    record QuestionCandidate(String metadata, String knowledgeId, String knowledgeBaseId) {
    }

    /** 知识库存在性 + 有效租户（跨租户分组用）。 */
    record KnowledgeBaseRef(String id, long tenantId) {
    }

    /** 标签身份（id + 所属知识库）。 */
    record TagRef(String id, String knowledgeBaseId) {
    }

    /** FAQ 推荐候选（随机池；动态 OR 范围）。 */
    List<QuestionCandidate> listRecommendedFaqChunks(QuestionScope scope, int limit);

    /** 文本 chunk 推荐候选（metadata 含 generatedQuestions）。 */
    List<QuestionCandidate> listRecentDocumentChunksWithQuestions(QuestionScope scope, int limit);

    /** 按 id 查知识库（不存在的静默丢弃，调用方保留原顺序）。 */
    List<KnowledgeBaseRef> findKnowledgeBases(List<String> kbIds);

    /** 按租户 + id 查标签（跨知识库；调用方自行校验所属库）。 */
    List<TagRef> findTags(long tenantId, List<String> tagIds);

    /** 标签展开到 knowledge id（distinct，OR 语义）。 */
    List<String> listKnowledgeIdsByTagIds(long tenantId, String knowledgeBaseId, List<String> tagIds);
}
