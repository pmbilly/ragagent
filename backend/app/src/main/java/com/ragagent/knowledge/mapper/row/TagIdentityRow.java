package com.ragagent.knowledge.mapper.row;

/** knowledge_tags 身份投影（跨知识库标签校验用）。 */
public class TagIdentityRow {

    private Long id;

    private Long knowledgeBaseId;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getKnowledgeBaseId() {
        return knowledgeBaseId;
    }

    public void setKnowledgeBaseId(Long knowledgeBaseId) {
        this.knowledgeBaseId = knowledgeBaseId;
    }
}
