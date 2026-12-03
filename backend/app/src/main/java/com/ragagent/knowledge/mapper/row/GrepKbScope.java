package com.ragagent.knowledge.mapper.row;

/** grep 范围：kb + tenant（mapper 内部形状）。 */
public class GrepKbScope {

    private Long knowledgeBaseId;
    private Long tenantId;

    public GrepKbScope() {
    }

    public GrepKbScope(Long knowledgeBaseId, Long tenantId) {
        this.knowledgeBaseId = knowledgeBaseId;
        this.tenantId = tenantId;
    }

    public Long getKnowledgeBaseId() {
        return knowledgeBaseId;
    }

    public void setKnowledgeBaseId(Long knowledgeBaseId) {
        this.knowledgeBaseId = knowledgeBaseId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }
}
