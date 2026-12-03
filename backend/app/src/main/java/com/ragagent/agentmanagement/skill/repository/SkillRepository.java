package com.ragagent.agentmanagement.skill.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ragagent.agentmanagement.skill.SkillEntity;
import com.ragagent.agentmanagement.skill.mapper.SkillMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * {@code skills}（B 类共享目录）表仓储：可见范围「平台内置层 + 本空间」单点表达在这里。
 *
 * <p>{@code tenantId == null} 时只返回平台层（fail closed）——缺少租户上下文绝不意味着
 * 看全部；共享目录读的语句级跳过登记在 {@code SharedCatalogStatements}。</p>
 */
@Repository
public class SkillRepository {

    private final SkillMapper mapper;

    public SkillRepository(SkillMapper mapper) {
        this.mapper = mapper;
    }

    /** 可见列表（slug ASC）。 */
    public List<SkillEntity> listVisible(Long tenantId) {
        LambdaQueryWrapper<SkillEntity> q = new LambdaQueryWrapper<SkillEntity>()
                .isNull(SkillEntity::getDeletedAt)
                .orderByAsc(SkillEntity::getSlug);
        visibleScope(q, tenantId);
        return mapper.selectList(q);
    }

    /** 可见范围内按 id 取；他空间行等同于不存在。 */
    public SkillEntity findVisibleById(Long id, Long tenantId) {
        LambdaQueryWrapper<SkillEntity> q = new LambdaQueryWrapper<SkillEntity>()
                .isNull(SkillEntity::getDeletedAt)
                .eq(SkillEntity::getId, id);
        visibleScope(q, tenantId);
        return mapper.selectOne(q);
    }

    /**
     * 可见范围内按 name / slug 命中（二选一），可排除自身 id（命名冲突判定）。
     */
    public List<SkillEntity> findVisibleByNameOrSlug(String name, String slug, Long excludeId,
            Long tenantId) {
        LambdaQueryWrapper<SkillEntity> q = new LambdaQueryWrapper<SkillEntity>()
                .isNull(SkillEntity::getDeletedAt);
        if (name != null) {
            q.eq(SkillEntity::getName, name);
        } else {
            q.eq(SkillEntity::getSlug, slug);
        }
        if (excludeId != null) {
            q.ne(SkillEntity::getId, excludeId);
        }
        visibleScope(q, tenantId);
        return mapper.selectList(q);
    }

    public void insert(SkillEntity row) {
        mapper.insert(row);
    }

    public void updateById(SkillEntity row) {
        mapper.updateById(row);
    }

    /** 平台内置层（{@code tenant_id IS NULL}）+ 本空间；null 只返回平台层。 */
    static void visibleScope(LambdaQueryWrapper<SkillEntity> q, Long tenantId) {
        if (tenantId == null) {
            q.isNull(SkillEntity::getTenantId);
            return;
        }
        q.and(w -> w.isNull(SkillEntity::getTenantId).or().eq(SkillEntity::getTenantId, tenantId));
    }
}
