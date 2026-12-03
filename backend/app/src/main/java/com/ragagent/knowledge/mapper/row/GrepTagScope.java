package com.ragagent.knowledge.mapper.row;

import java.util.List;

/** grep 范围：kb + tenant + tagIds（mapper 内部形状）。 */
public class GrepTagScope {

    private Long knowledgeBaseId;
    private Long tenantId;
    private List<Long> tagIds;

    public GrepTagScope() {
    }

    public GrepTagScope(Long knowledgeBaseId, Long tenantId, List<Long> tagIds) {
        this.knowledgeBaseId = knowledgeBaseId;
        this.tenantId = tenantId;
        this.tagIds = tagIds;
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

    public List<Long> getTagIds() {
        return tagIds;
    }

    public void setTagIds(List<Long> tagIds) {
        this.tagIds = tagIds;
    }
}
