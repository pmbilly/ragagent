package com.ragagent.arch;




import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import java.nio.file.Files;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 分包重构期（2026-11-19 起）的域间边界规则。
 *
 * <p>与 {@link ArchitectureRulesTest} 的分工：那个类守住已经定型的代码级约定（A1~A20），
 * 这个类守域间边界与清单对账——都是<b>棘轮</b>，基线只许减不许增。</p>
 *
 * <ol>
 *   <li><b>跨域直连</b>：A 域不得 import B 域的 {@code repository / mapper / domain /
 *       service / controller} 子包。跨域只允许走 {@code api}（对外契约）与 {@code dto}
 *       （数据形状）。</li>
 *   <li><b>注解 SQL 棘轮</b>：主码方法上的 {@code @Select / @Insert / @Update / @Delete}
 *       只许减。注解 SQL 绕开实体 resultMap（jsonb/TypeHandler 不生效），且迁移时
 *       无法被 Wrapper 规则约束；本次不要求清零（存量 300+ 方法，属数据访问专项），
 *       只保证分包重构不会顺手再添。</li>
 *   <li><b>域清单对账（2026-11-29，WP1）</b>：实际顶层包集合 ↔ 人工批准域清单双向对账——
 *       新增域未登记、登记域消失、两份清单（{@link #DOMAINS} 与
 *       {@link ArchitectureRulesTest} 的 B257 域名单）不同源，任何一样都红。
 *       旧清单含 9 个已消失的域（wiki/im/system/embedchannel/settings/approval/
 *       evaluation/skill/tenant）且漏 {@code channel}/{@code customer}，规则对真实结构失明。</li>
 * </ol>
 *
 * <p>规则都<b>不引入新依赖</b>：用 ArchUnit 已导入的 {@code MAIN} 集合表达，
 * 基线是代码内常量（与 A6/A8/A9 同口径），不用 FreezingArchRule 的存储文件。</p>
 */
class PackageRestructureBoundaryTest {

    /**
     * 17 个业务域（<b>人工维护</b>的批准清单，不从包结构生成）；
     * 与 app 模块（组合根）的真实顶层包双向对账（见 {@link #topLevelPackagesMatchApprovedDomains()}）。
     *
     * <p>2026-11-29（WP1）换锚：摘除已消失的 wiki / im（并 channel）/ system /
     * embedchannel（并 channel）/ tenant（并 auth）/ settings / approval / evaluation /
     * skill，纳入真实的 {@code channel} / {@code customer}。</p>
     */
    private static final Set<String> DOMAINS = Set.of(
            "agentmanagement", "agenttools", "audit", "auth", "channel", "customer", "datasource",
            "favorite", "initialization", "knowledge", "mcp", "memory", "model", "session", "storage",
            "vectorstore", "websearch");

    /**
     * app 模块顶层包里<b>不算域</b>的面（对账白名单）：组合根装配层。
     * 新增非域顶层包（如基础设施面）必须登记到这里或 DOMAINS，二者都不在即红。
     */
    private static final Set<String> NON_DOMAIN_PACKAGES = Set.of("config");

    /** 跨域只允许进 `api` / `dto`；以下子包直连即违规。 */
    private static final Set<String> FORBIDDEN_TARGETS =
            Set.of("repository", "mapper", "domain", "service", "controller", "adapter");

    /**
     * 跨域直连基线：<b>已清零（2026-11-29，WP1）</b>——零容忍，新增即红。
     *
     * <p>历史条目与清零路径：</p>
     * <ul>
     *   <li>{@code knowledge -> wiki.service} / 反向四条（P3-0）：wiki 改注入
     *       {@code contract.knowledge.ChunkPort} / {@code KnowledgeFinalizePort}，
     *       knowledge 改注入 {@code contract.wiki.WikiIngestPort} / {@code WikiKnowledgeFinalizer}。</li>
     *   <li>{@code session -> agentmanagement.service}（WP1）：唯一边是四个 session 类 import
     *       {@code AgentConfigJson}——它是 agent config jsonb 的契约语义，属公开 API 面，
     *       移入 {@code agentmanagement.api} 后边消失（纯移动，无行为变化）。</li>
     * </ul>
     */
    private static final Set<String> CROSS_DOMAIN_BASELINE = Set.of();

    /**
     * 注解 SQL 基线：主码里带 {@code @Select/@Insert/@Update/@Delete} 的方法数。
     *
     * <p>2026-11-25 上调 282 → 299（登记）：C 端客户域（customer 两 mapper、session 的
     * 客户/访客历史查询）与 embed 渠道两批（SSO 密钥定向 UPDATE、登录改归 claim）沿用
     * 各域既有的注解 Mapper 风格，共 +17 个方法；改走 XML 属后续统一动作，不随本批做。</p>
     *
     * <p>2026-12-03 下调 299 → 295：Task 1 favorite 四条语句迁
     * {@code resources/mapper/favorite/UserResourceFavoriteMapper.xml}；每迁一个域同步下调。</p>
     *
     * <p>2026-12-03 下调 295 → 293：Task 2 删除 {@code ModelUsageMapper} 两条跨域直查，
     * 引用关系收回属主域的 {@code ModelReferenceProvider}。</p>
     *
     * <p>2026-12-03 下调 293 → 292：Task 2 删除 {@code AgentQuestionMapper} 五条跨域直查，
     * 四条语句迁入 knowledge（表属主），{@code findKbs} 改走 KnowledgeBaseRepository 的
     * BaseMapper 查询（不再产生注解语句）。</p>
     *
     * <p>2026-12-03 下调 292 → 272：Task 3 vectorstore 6 + websearch 6 + customer 7 +
     * passport 1 条语句迁 XML（jsonb 两向映射；customer 手写租户条件清零）。</p>
     *
     * <p>2026-12-03 下调 272 → 241：Task 4 auth 14（API Key 12 + Tenant 1 + User 1）+
     * datasource 12 + CustomAgent 5 迁 XML；新增 TenantMapper.adjustStorageUsed 落在 XML
     * （配额适配器去 JdbcTemplate，不产生新注解）。</p>
     *
     * <p>2026-12-03 下调 241 → 217：Task 5 channel 24 条（IM 10 / Embed 8 / ChannelSession 6）
     * 迁 XML；ImChannel 跨 agent 列表改本表查询 + agentmanagement api。</p>
     *
     * <p>2026-12-03 下调 217 → 195：Task 5 session 22 条（Session 12 / Message 7 /
     * MessageSuggestion 3）迁 XML；其中 3 条 im_channel_sessions 跨域读登记为 legacy 例外。</p>
     *
     * <p>2026-12-03 下调 195 → 169：Task 6 mcp 26 条（metadata 7 / service 6 / approval 5 /
     * OAuth token 5 / client 3）迁 XML。</p>
     *
     * <p>2026-12-03 下调 169 → 138：Task 8 knowledge 31 条（Chunk 6 / KnowledgeTag 25）
     * 迁 XML；KnowledgeSpanRepository 的 JDBC 语句另迁 KnowledgeSpanMapper XML。</p>
     *
     * <p>2026-12-03 下调 138 → 0：Task 7 wiki 53 + Task 9/10 memory 85 迁 XML
     * （含 MemoryItemEmbeddingMapper 的 bytea/halfvec）。注解 SQL 清零终态；后续新增
     * 自定义 SQL 必须走 XML。</p>
     *
     * <p>只拦增量：分包重构（移动包、合并 Ops）不应该改变这个数字。</p>
     */
    private static final long ANNOTATED_SQL_BASELINE = 0L;

    /** 与 {@link DataAccessManifests} 共用一份注解口径（全限定写法同样命中）。 */
    private static final Set<Class<? extends java.lang.annotation.Annotation>> SQL_ANNOTATIONS =
            DataAccessManifests.SQL_ANNOTATIONS;

    @Test
    @DisplayName("R-1：跨域不得直连对方的 repository/mapper/domain/service/controller（棘轮）")
    void crossDomainDirectDependency() {
        Set<String> actual = new TreeSet<>();
        for (JavaClass clazz : ArchitectureRulesTest.MAIN) {
            String from = domainOf(clazz.getPackageName());
            if (from == null) {
                continue;
            }
            for (Dependency dep : clazz.getDirectDependenciesFromSelf()) {
                String targetPkg = dep.getTargetClass().getPackageName();
                String to = domainOf(targetPkg);
                if (to == null || to.equals(from)) {
                    continue;
                }
                String sub = subPackageOf(targetPkg, to);
                if (FORBIDDEN_TARGETS.contains(sub)) {
                    actual.add(from + " -> " + to + "." + sub);
                }
            }
        }
        ratchet("R-1 跨域直连", CROSS_DOMAIN_BASELINE, actual);
    }

    @Test
    @DisplayName("R-2：主码注解 SQL（@Select/@Insert/@Update/@Delete）只减不增")
    void annotatedSqlRatchet() {
        long actual = ArchitectureRulesTest.MAIN.stream()
                .flatMap(clazz -> clazz.getMethods().stream())
                .filter(method -> SQL_ANNOTATIONS.stream().anyMatch(method::isAnnotatedWith))
                .count();
        assertThat(actual)
                .as("R-2 注解 SQL：基线 %d 个方法，实测 %d；新增即红（自定义 SQL 走 Mapper XML "
                        + "或 Repository），清理后同步下调基线", ANNOTATED_SQL_BASELINE, actual)
                .isEqualTo(ANNOTATED_SQL_BASELINE);
    }

    /**
     * R-3：实际顶层包集合 ↔ 批准域清单，双向对账（2026-11-29，WP1）。
     *
     * <p>三个失败面：</p>
     * <ul>
     *   <li><b>新增未登记</b>：app 模块出现新顶层包而既不在 {@link #DOMAINS} 也不在
     *       {@link #NON_DOMAIN_PACKAGES} ——先论证它是域还是非域面，登记后再动结构；</li>
     *   <li><b>登记域消失</b>：{@link #DOMAINS} 里的域在磁盘上不存在——清单已失真，
     *       依赖它的规则（R-1 的 from/to 判定）对真实结构失明；</li>
     *   <li><b>清单不同源</b>：{@code ArchitectureRulesTest} 的 B257 域名单
     *       （agenttools/agentmanagement 不得直连的业务域 service/mapper）与
     *       {@link #DOMAINS} 脱钩——两份清单各管一条规则，不同源则一处换锚另一处漂移
     *       （旧清单 9 域失真正是这么发生的）。</li>
     * </ul>
     *
     * <p>批准清单是<b>人工维护</b>的约束常量，不从当前包结构生成期望值——
     * 本测试只做现实与约束的对账，不做现实对现实的复制。</p>
     */
    @Test
    @DisplayName("R-3：实际顶层包 ↔ 批准域清单双向对账（未登记即红 / 登记域消失即红 / 清单不同源即红）")
    void topLevelPackagesMatchApprovedDomains() throws java.io.IOException {
        java.nio.file.Path appRoot = SourceRoots.backend("main").stream()
                .filter(p -> p.toString().endsWith("backend/app/src/main/java"))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("找不到 app 模块源根：SourceRoots 清单已漂移"));
        java.nio.file.Path domainRoot = appRoot.resolve("com/ragagent");
        Set<String> actual = new TreeSet<>();
        try (var walk = java.nio.file.Files.list(domainRoot)) {
            walk.filter(Files::isDirectory).forEach(d -> actual.add(d.getFileName().toString()));
        }

        Set<String> unregistered = new TreeSet<>(actual);
        unregistered.removeAll(DOMAINS);
        unregistered.removeAll(NON_DOMAIN_PACKAGES);
        assertThat(unregistered)
                .as("R-3 新增顶层包未登记：先论证它是业务域（登记进 DOMAINS）还是非域面"
                        + "（登记进 NON_DOMAIN_PACKAGES），否则依赖域清单的规则对它失明")
                .isEmpty();
        Set<String> vanished = new TreeSet<>(DOMAINS);
        vanished.removeAll(actual);
        assertThat(vanished)
                .as("R-3 批准域清单里的域在 app 模块已不存在：清单失真，请换锚"
                        + "（合并/解散走 NON_DOMAIN_PACKAGES 或直接摘除，并同步消费方基线）")
                .isEmpty();

        // B257 域名单（ArchitectureRulesTest）必须与 DOMAINS 同源：适配包自身在
        // DOMAINS 里（它们有跨域边界要管），但在 B257 名单里排除（适配包自己的
        // service/mapper 不算"业务域"——那会假阳性自指）。
        Set<String> expectedForbidden = new TreeSet<>(DOMAINS);
        expectedForbidden.removeAll(Set.of("agentmanagement", "agenttools"));
        assertThat(new TreeSet<>(java.util.Arrays.asList(ArchitectureRulesTest.FORBIDDEN_DOMAIN_PACKAGES)))
                .as("R-3 ArchitectureRulesTest.FORBIDDEN_DOMAIN_PACKAGES 与 PackageRestructureBoundaryTest"
                        + ".DOMAINS 不同源（差异即两份清单漂移）")
                .isEqualTo(expectedForbidden);
    }

    /** `com.ragagent.<域>...` → `<域>`；不在批准域清单内返回 null。 */
    private static String domainOf(String packageName) {
        String prefix = "com.ragagent.";
        if (!packageName.startsWith(prefix)) {
            return null;
        }
        String rest = packageName.substring(prefix.length());
        int dot = rest.indexOf('.');
        String second = dot < 0 ? rest : rest.substring(0, dot);
        return DOMAINS.contains(second) ? second : null;
    }

    /** `com.ragagent.<域>.<子包>...` → `<子包>`；域根包下直接放类时返回空串。 */
    private static String subPackageOf(String packageName, String domain) {
        String rest = packageName.substring(("com.ragagent." + domain).length());
        if (rest.startsWith(".")) {
            rest = rest.substring(1);
        }
        int dot = rest.indexOf('.');
        return dot < 0 ? rest : rest.substring(0, dot);
    }

    /** 与 {@link ArchitectureRulesTest} 同口径的双断言棘轮：新增即红，条目不再违例也红。 */
    private static void ratchet(String rule, Set<String> baseline, Set<String> actual) {
        Set<String> fresh = new TreeSet<>(actual);
        fresh.removeAll(baseline);
        assertThat(fresh)
                .as(rule + "：基线外新增——跨域只能走对方的 api 包；确属必要先在方案文档论证并登记")
                .isEmpty();
        Set<String> stale = new TreeSet<>(baseline);
        stale.removeAll(actual);
        assertThat(stale)
                .as(rule + "：基线条目已不再违例——清理已完成，请删除条目收紧基线")
                .isEmpty();
    }
}
