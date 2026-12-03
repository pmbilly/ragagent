package com.ragagent.config;

import java.util.Set;

/**
 * 允许跳过 TenantLine 等值注入的「共享目录读」语句清单（只对 B 类 4 表生效）。
 *
 * <p>这些语句的 WHERE 已自带「本租户 + 平台内置」范围，再叠一层
 * {@code tenant_id = 当前租户} 会把内置行隐藏。跳过注入不等于放行：语句自身的
 * 可见性条件保留，RLS 的 B 类读策略仍会再校验一次。</p>
 *
 * <p>新增条目必须能回答：该语句是否真的需要读内置行？私有行查询不得登记。
 * {@code SystemChannelRegistryTest} 不覆盖本清单，评审时逐条对照 SQL。</p>
 */
public final class SharedCatalogStatements {

    public static final Set<String> IDS = Set.of(
            // models：本租户 + is_builtin
            "com.ragagent.model.mapper.ModelMapper.selectOne",
            "com.ragagent.model.mapper.ModelMapper.selectWithCursor",
            "com.ragagent.model.mapper.ModelMapper.selectList",
            // skills：tenant_id IS NULL（平台内置）+ 本租户
            "com.ragagent.agentmanagement.skill.mapper.SkillMapper.selectOne",
            "com.ragagent.agentmanagement.skill.mapper.SkillMapper.selectWithCursor",
            "com.ragagent.agentmanagement.skill.mapper.SkillMapper.selectList",
            // mcp_services：tenant_id = ? OR is_builtin
            "com.ragagent.mcp.mapper.McpServiceMapper.getByIdForTenant",
            "com.ragagent.mcp.mapper.McpServiceMapper.listForTenant",
            "com.ragagent.mcp.mapper.McpServiceMapper.listEnabledForTenant",
            "com.ragagent.mcp.mapper.McpServiceMapper.listByIdsForTenant");

    private SharedCatalogStatements() {
    }
}
