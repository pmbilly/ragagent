package com.ragagent.knowledge.mapper.row;

/** knowledge_id → count 分组行（grep count 回填）。 */
public class KnowledgeCountRow {

    private Long knowledgeId;
    private int cnt;

    public Long getKnowledgeId() {
        return knowledgeId;
    }

    public void setKnowledgeId(Long knowledgeId) {
        this.knowledgeId = knowledgeId;
    }

    public int getCnt() {
        return cnt;
    }

    public void setCnt(int cnt) {
        this.cnt = cnt;
    }
}
