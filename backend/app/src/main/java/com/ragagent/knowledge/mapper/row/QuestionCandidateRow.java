package com.ragagent.knowledge.mapper.row;

/** chunks 候选查询投影（metadata 为原始 JSON 文本，由上层按域类型解析）。 */
public class QuestionCandidateRow {

    private Long knowledgeId;

    private Long knowledgeBaseId;

    private String metadata;

    public Long getKnowledgeId() {
        return knowledgeId;
    }

    public void setKnowledgeId(Long knowledgeId) {
        this.knowledgeId = knowledgeId;
    }

    public Long getKnowledgeBaseId() {
        return knowledgeBaseId;
    }

    public void setKnowledgeBaseId(Long knowledgeBaseId) {
        this.knowledgeBaseId = knowledgeBaseId;
    }

    public String getMetadata() {
        return metadata;
    }

    public void setMetadata(String metadata) {
        this.metadata = metadata;
    }
}
