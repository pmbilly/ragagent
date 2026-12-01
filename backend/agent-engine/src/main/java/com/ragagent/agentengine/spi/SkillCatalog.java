package com.ragagent.agentengine.spi;

import java.util.List;

/**
 * 技能运行期只读端口：只给引擎提供可见技能的 slug 与 SKILL.md 原文。
 *
 * <p>技能管理（CRUD、冲突/只读/引用保护）属于 app 的 {@code SkillCatalogService}，
 * 由 {@code SkillCatalogAdapter} 映射为本端口的 {@link SkillRecord}。</p>
 */
public interface SkillCatalog {

    /** 技能文件固定名。 */
    String SKILL_FILE_NAME = "SKILL.md";

    /** 可见目录（平台内置 + 当前空间）；运行期只读。 */
    List<SkillRecord> listVisible(Long tenantId);
}
