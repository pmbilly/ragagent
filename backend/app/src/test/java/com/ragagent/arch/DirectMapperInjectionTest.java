package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.apache.ibatis.annotations.Mapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Repository 收口（蓝图 5.11 规则 1/11）：MyBatis Mapper 只由所属域的
 * Repository/Mapper 基础设施依赖，Controller、Service、Adapter、Wiring 不得直接注入。
 *
 * <p>判定按真实 MyBatis Mapper（{@code @Mapper} 或继承 {@code BaseMapper}），不是
 * {@code *Mapper} 简单名——Jackson 的 {@code ObjectMapper} 不是 Mapper，不会被误伤。</p>
 *
 * <p>存量 12 个非 Repository 消费者登记在基线，Task 12 清零后基线必须为空；
 * 基线外新增即红，清理后未删条目也红（双向棘轮）。</p>
 */
class DirectMapperInjectionTest {

    /** 存量直注 Mapper 的非 Repository 类 → 去向（Task 12 清零）。 */
    private static final Map<String, String> BASELINE = Map.ofEntries(
            Map.entry("com.ragagent.memory.adapter.CustomerMemoryErasureAdapter", "客户记忆擦除适配器，Task 12 改端口"),
            Map.entry("com.ragagent.memory.adapter.CustomerMemoryStatsAdapter", "客户记忆统计适配器，Task 12 改端口"),
            Map.entry("com.ragagent.auth.adapter.AdminUserAdapter", "管理端用户适配器，Task 12 收口"),
            Map.entry("com.ragagent.auth.adapter.TenantStorageQuotaAdapter", "存储配额适配器，Task 4 改 TenantRepository/api"),
            Map.entry("com.ragagent.mcp.oauth.OAuthManager", "OAuth 管理器直注 Mapper，Task 12 收口"),
            Map.entry("com.ragagent.mcp.oauth.wiring.McpOAuthWiring", "OAuth 装配直注 Mapper，Task 12 收口"),
            Map.entry("com.ragagent.knowledge.adapter.KnowledgeBaseLookupAdapter", "知识库查找适配器，Task 12 收口"),
            Map.entry("com.ragagent.model.adapter.ModelCatalogAdapter", "模型目录适配器，Task 12 收口"),
            Map.entry("com.ragagent.agentmanagement.adapter.AgentLookupAdapter", "Agent 查找适配器，Task 12 收口"),
            Map.entry("com.ragagent.agentmanagement.skill.SkillCatalogService", "技能目录服务，Task 11/12 收口"),
            Map.entry("com.ragagent.session.adapter.CustomerActivityAdapter", "客户活动适配器，Task 12 收口"),
            Map.entry("com.ragagent.session.adapter.CustomerSessionErasureAdapter", "客户会话擦除适配器，Task 12 收口"));

    @Test
    @DisplayName("Mapper 只被所属域 Repository/Mapper 基础设施依赖（双向棘轮）")
    void mappersOnlyInjectedByRepositoryInfrastructure() {
        Set<String> actual = new TreeSet<>();
        for (JavaClass clazz : ArchitectureRulesTest.MAIN) {
            if (isMapper(clazz) || isRepositoryInfrastructure(clazz)) {
                continue;
            }
            for (Dependency dependency : clazz.getDirectDependenciesFromSelf()) {
                if (dependency.getTargetClass().equals(clazz)) {
                    continue;
                }
                if (isMapper(dependency.getTargetClass())) {
                    actual.add(clazz.getName());
                }
            }
        }
        assertThat(actual)
                .as("Mapper 直注面：基线 %s，实测 %s；新增直注先改 Repository/端口，再同步收紧基线",
                        BASELINE.keySet(), actual)
                .isEqualTo(BASELINE.keySet());
        assertThat(actual)
                .as("检测面为空：Mapper 判定或依赖导入失效时会静默通过")
                .isNotEmpty();
        assertThat(actual)
                .as("探针：OAuthManager 直注 Mapper 必须被识别（当前应命中基线）")
                .contains("com.ragagent.mcp.oauth.OAuthManager");

        Set<String> stale = new TreeSet<>(BASELINE.keySet());
        stale.removeAll(actual);
        assertThat(stale)
                .as("基线条目已不再直注 Mapper：随清理同步删除基线条目，防止规则空转")
                .isEmpty();
    }

    private static boolean isMapper(JavaClass clazz) {
        return clazz.isAnnotatedWith(Mapper.class) || clazz.isAssignableTo(BaseMapper.class);
    }

    private static boolean isRepositoryInfrastructure(JavaClass clazz) {
        String name = clazz.getPackageName();
        return name.contains(".repository") || name.endsWith(".repository") || name.contains(".mapper");
    }
}
