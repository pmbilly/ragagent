package com.ragagent.knowledge.mapper.row;

/** knowledge_id → tag_id 对（SearchAuth fetchTags）。 */
public class KnowledgeTagPairRow {

    private Long knowledgeId;
    private Long tagId;

    public Long getKnowledgeId() {
        return knowledgeId;
    }

    public void setKnowledgeId(Long knowledgeId) {
        this.knowledgeId = knowledgeId;
    }

    public Long getTagId() {
        return tagId;
    }

    public void setTagId(Long tagId) {
        this.tagId = tagId;
    }
}
