package com.ragagent.agentmanagement.adapter;

import com.ragagent.agentengine.spi.SkillCatalog;
import com.ragagent.agentengine.spi.SkillRecord;
import com.ragagent.agentmanagement.skill.SkillCatalogService;
import java.util.List;

/** 技能管理服务 → 引擎运行期只读端口的 adapter。 */
public final class SkillCatalogAdapter implements SkillCatalog {

    private final SkillCatalogService service;

    public SkillCatalogAdapter(SkillCatalogService service) {
        this.service = service;
    }

    @Override
    public List<SkillRecord> listVisible(Long tenantId) {
        return service.listVisible(tenantId).stream()
                .map(row -> new SkillRecord(row.slug(), row.content()))
                .toList();
    }
}
