package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.ragagent.config.MybatisPlusConfig;
import com.ragagent.config.TenantDataSourceWiring;
import com.ragagent.framework.persistence.TenantSystemScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.domain.KnowledgeTagReferenceCount;
import com.ragagent.knowledge.mapper.KnowledgeTagMapper;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 真实 PostgreSQL 租户隔离测试（部署同款镜像 + 完整迁移 + 真实数据源链路）。
 *
 * <p><b>主测试组合</b>：tenant-line {@code off} + Guard {@code enforce} + 软删 Guard
 * {@code enforce}——证明「手写租户条件 + Guard + RLS」三层在无 SQL 改写时已自足。
 * tenant-line {@code auto}（application.yml 出厂缺省）由
 * {@code PostgresTenantLineAutoIT} 单独覆盖。</p>
 *
 * <p><b>链路</b>：应用上下文经 {@code TenantDataSourceWiring} 装配
 * Hikari + {@code TenantAwareDataSource}（借出绑定 {@code app.tenant_id}、归还清理），
 * 启动期自动执行 ragagent_app 的 NOSUPERUSER/NOBYPASSRLS/非表属主断言。
 * 管理员账号仅用于迁移与播种（对应生产 DB_OWNER_USER 语义），隔离断言一律走
 * ragagent_app（或 ragagent_tool）。</p>
 *
 * <p><b>跳过语义</b>：{@code RAGAGENT_PG_IT=true} 才执行；未设时 JUnit 记为 skipped
 * （原因可见）——绝不把缺 Docker 静默算进「通过」。</p>
 */
@SpringBootTest(classes = PostgresTenantIsolationIT.ItConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class PostgresTenantIsolationIT {

    @Configuration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class})
    @Import({TenantDataSourceWiring.class, MybatisPlusConfig.class, KnowledgeTagRepository.class})
    @MapperScan("com.ragagent.knowledge.mapper")
    static class ItConfig {
    }

    @Autowired
    private DataSource dataSource;
    @Autowired
    private KnowledgeTagMapper tagMapper;
    /** 引用统计值对象经 Repository 层直测（WP1：不只覆盖 Mapper/SQL）。 */
    @Autowired
    private KnowledgeTagRepository tagRepository;
    @Autowired
    private PlatformTransactionManager txManager;

    private JdbcTemplate appJdbc;
    private JdbcTemplate adminJdbc;

    /** 租户 id 分配器：tenants.id 是 integer；每个用例独占 id，套件内互不依赖顺序。 */
    private static final AtomicInteger TENANT_SEQ = new AtomicInteger(9200);

    private int tenantA;
    private int tenantB;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        var pg = PostgresTenantIsolationInfra.start();
        registry.add("spring.datasource.url", () -> PostgresTenantIsolationInfra.appJdbcUrl(pg));
        registry.add("spring.datasource.username", () -> PostgresTenantIsolationInfra.APP_USER);
        registry.add("spring.datasource.password", () -> PostgresTenantIsolationInfra.APP_PASSWORD);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        // 单连接池：A→B→无上下文的复用断言必须拿到同一物理连接才有意义
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "1");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        registry.add("spring.flyway.enabled", () -> "false");
        // 主测试组合：无 SQL 改写，靠手写谓词 + Guard + RLS
        registry.add("ragagent.persistence.tenant-line", () -> "off");
        registry.add("ragagent.persistence.tenant-filter-guard", () -> "enforce");
        registry.add("ragagent.persistence.soft-delete-guard", () -> "enforce");
    }

    @BeforeAll
    static void startInfra() {
        PostgresTenantIsolationInfra.start();
    }

    @BeforeEach
    void allocateTenants() {
        appJdbc = new JdbcTemplate(dataSource);
        var pg = PostgresTenantIsolationInfra.start();
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(
                pg.getJdbcUrl(), PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD));
        tenantA = TENANT_SEQ.incrementAndGet();
        tenantB = TENANT_SEQ.incrementAndGet();
        seedTenant(tenantA);
        seedTenant(tenantB);
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    // ── 播种（管理员账号 = 生产 DB_OWNER_USER 语义；断言不走这些连接） ──

    private void seedTenant(int tenantId) {
        adminJdbc.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", tenantId,
                "it-tenant-" + tenantId);
    }

    /** 知识域 id 由租户确定性派生（bigint）：kb=tenant*1000+1，各类实体再取固定段偏移。 */
    private static long kbIdOf(int tenantId) {
        return tenantId * 1000L + 1;
    }

    private static long tagIdOf(int tenantId, int index) {
        return tenantId * 1000L + 100 + index;
    }

    private static long knowledgeIdOf(int tenantId, int index) {
        return tenantId * 1000L + 200 + index;
    }

    private static long chunkIdOf(int tenantId, int index) {
        return tenantId * 1000L + 300 + index;
    }

    private void seedTag(int tenantId, long tagId, long kbId, String name) {
        adminJdbc.update("""
                INSERT INTO knowledge_tags (id, tenant_id, knowledge_base_id, name, sort_order)
                VALUES (?, ?, ?, ?, 0)
                """, tagId, tenantId, kbId, name);
    }

    private void seedKnowledge(int tenantId, long knowledgeId, long kbId, String title) {
        adminJdbc.update("""
                INSERT INTO knowledges (id, tenant_id, knowledge_base_id, type, title, source)
                VALUES (?, ?, ?, 'text', ?, 'it://seed')
                """, knowledgeId, tenantId, kbId, title);
    }

    private void seedChunkWithTag(int tenantId, long chunkId, long kbId, long knowledgeId,
                                  long tagId) {
        adminJdbc.update("""
                INSERT INTO chunks (id, tenant_id, knowledge_base_id, knowledge_id, content,
                                    chunk_index, start_at, end_at, tag_id)
                VALUES (?, ?, ?, ?, 'seed-content', 0, 0, 1, ?)
                """, chunkId, tenantId, kbId, knowledgeId, tagId);
    }

    private void asTenant(long tenantId, Runnable body) {
        TenantContext.set(tenantId, null, null, false, null, false);
        try {
            body.run();
        } finally {
            TenantContext.clear();
        }
    }

    private String currentSetting() {
        try (Connection connection = dataSource.getConnection();
             var st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT current_setting('app.tenant_id', true)")) {
            rs.next();
            return rs.getString(1);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ── 1. 运行角色与连接链路 ────────────────────────────────────────────

    @Test
    @DisplayName("运行角色 ragagent_app：NOSUPERUSER/NOBYPASSRLS/非 public 表属主（启动断言之外的显式固化）")
    void runtimeRoleIsNonPrivileged() {
        try (Connection connection = dataSource.getConnection();
             var st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean(1)).as("rolsuper").isFalse();
                assertThat(rs.getBoolean(2)).as("rolbypassrls").isFalse();
            }
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*) FROM pg_class c JOIN pg_roles r ON r.oid = c.relowner
                    WHERE r.rolname = current_user
                      AND c.relnamespace = 'public'::regnamespace
                      AND c.relkind IN ('r', 'p') AND c.relname <> 'flyway_schema_history'
                    """)) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong(1)).as("app 角色名下 public 表数").isZero();
            }
            assertThat(st.executeQuery("SELECT current_user").next()).isTrue();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("连接按 A→B→无上下文 复用，池内无租户上下文残留")
    void connectionReuseLeavesNoTenantResidue() {
        asTenant(tenantA, () -> assertThat(currentSetting()).isEqualTo(String.valueOf(tenantA)));
        asTenant(tenantB, () -> assertThat(currentSetting()).isEqualTo(String.valueOf(tenantB)));
        // 无上下文借出：NORMAL 空串语义——普通租户表得到空集合，而非上一次租户的数据
        assertThat(currentSetting()).isEmpty();
    }

    @Test
    @DisplayName("事务提交/回滚后上下文均被清理；事务内为 local 设置")
    void transactionCommitAndRollbackClearContext() {
        TransactionTemplate template = new TransactionTemplate(txManager);
        // 提交路径
        asTenant(tenantA, () -> template.executeWithoutResult(status ->
                assertThat(currentSetting()).isEqualTo(String.valueOf(tenantA))));
        assertThat(currentSetting()).as("提交后残留").isEmpty();
        // 回滚路径
        asTenant(tenantB, () -> template.executeWithoutResult(status -> {
            assertThat(currentSetting()).isEqualTo(String.valueOf(tenantB));
            status.setRollbackOnly();
        }));
        assertThat(currentSetting()).as("回滚后残留").isEmpty();
    }

    // ── 2. 同租户读写（真实链路经 mapper） ───────────────────────────────

    @Test
    @DisplayName("同租户 CRUD 经 mapper 正常工作（insert→read→update→delete）")
    void sameTenantCrudViaMapperWorks() {
        long tagId = tagIdOf(tenantA, 1);
        long kbId = kbIdOf(tenantA);
        asTenant((long) tenantA, () -> {
            KnowledgeTag tag = newTag(tagId, (long) tenantA, kbId, "A标签");
            assertThat(tagMapper.insertTagPg(tag)).isEqualTo(1);
            KnowledgeTag loaded = tagMapper.selectByTenantAndId(tenantA, tagId);
            assertThat(loaded).isNotNull();
            assertThat(loaded.getName()).isEqualTo("A标签");
            assertThat(loaded.getSeqId()).as("PG 侧 seq 由列默认序列分配").isPositive();

            loaded.setName("A标签-改");
            assertThat(tagMapper.updateTag(loaded)).isEqualTo(1);
            assertThat(tagMapper.selectByTenantAndId(tenantA, tagId).getName()).isEqualTo("A标签-改");

            assertThat(tagMapper.deleteByTenantAndId(tenantA, tagId)).isEqualTo(1);
            assertThat(tagMapper.selectByTenantAndId(tenantA, tagId)).isNull();
        });
    }

    // ── 3. 跨租户读取/写入 ───────────────────────────────────────────────

    @Test
    @DisplayName("跨租户 SELECT 不可见（按 id/名称/列表均过滤）")
    void crossTenantReadIsInvisible() {
        long aTag = tagIdOf(tenantA, 1);
        long bTag = tagIdOf(tenantB, 1);
        long kbA = kbIdOf(tenantA);
        long kbB = kbIdOf(tenantB);
        seedTag(tenantA, aTag, kbA, "A的标签");
        seedTag(tenantB, bTag, kbB, "B的标签");

        asTenant((long) tenantA, () -> {
            assertThat(tagMapper.selectByTenantAndId(tenantA, bTag)).isNull();
            assertThat(tagMapper.selectByTenantAndId(tenantA, aTag)).isNotNull();
            assertThat(tagMapper.countByKB(tenantA, kbB, null)).isZero();
            assertThat(tagMapper.listByKBKeyword(tenantA, kbA, "B的标签", 10, 0)).isEmpty();
        });
    }

    @Test
    @DisplayName("跨租户 UPDATE/DELETE 无效果（RLS USING 过滤，0 行受影响）")
    void crossTenantWriteHasNoEffect() {
        long aTag = tagIdOf(tenantA, 1);
        long bTag = tagIdOf(tenantB, 1);
        long kbA = kbIdOf(tenantA);
        long kbB = kbIdOf(tenantB);
        seedTag(tenantA, aTag, kbA, "A的标签");
        seedTag(tenantB, bTag, kbB, "B的标签");

        asTenant((long) tenantA, () -> {
            KnowledgeTag bRow = newTag(bTag, (long) tenantB, kbB, "B的标签");
            bRow.setName("被A改");
            assertThat(tagMapper.updateTag(bRow)).as("跨租户 UPDATE").isZero();
            assertThat(tagMapper.deleteByTenantAndId(tenantB, bTag)).as("跨租户 DELETE").isZero();
            assertThat(tagMapper.deleteUnusedTags(tenantB, kbB)).as("跨租户清理").isZero();
        });
        assertThat(adminJdbc.queryForObject(
                "SELECT name FROM knowledge_tags WHERE id = ?", String.class, bTag))
                .as("B 的标签未被改动").isEqualTo("B的标签");
    }

    @Test
    @DisplayName("跨租户 INSERT 与关系行属主不匹配被 WITH CHECK 拒绝")
    void crossTenantInsertAndRelationOwnershipRejected() {
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long aTag = tagIdOf(tenantA, 1);
        long kbA = kbIdOf(tenantA);
        long foreignTagId = tagIdOf(tenantB, 1);
        seedKnowledge(tenantA, aKnowledge, kbA, "A的知识");
        seedTag(tenantA, aTag, kbA, "A的标签");

        asTenant((long) tenantA, () -> {
            KnowledgeTag foreign = newTag(foreignTagId, (long) tenantB, kbA, "伪属主");
            assertThatThrownBy(() -> tagMapper.insertTagPg(foreign))
                    .as("tenant_id=B 而上下文=A 的 INSERT")
                    .hasMessageContaining("row-level security");
            assertThatThrownBy(() -> tagMapper.insertRelation(aKnowledge, aTag, tenantB))
                    .as("关系行属主与父级不一致的 INSERT")
                    .hasMessageContaining("row-level security");
            assertThat(tagMapper.insertRelation(aKnowledge, aTag, tenantA)).isEqualTo(1);
        });
        assertThat(adminJdbc.queryForObject(
                "SELECT count(*) FROM knowledge_tags WHERE id = ?", Long.class, foreignTagId))
                .as("伪属主行未落库").isZero();
        assertThat(adminJdbc.queryForObject(
                "SELECT tenant_id FROM knowledge_tag_relations WHERE knowledge_id = ?",
                Integer.class, aKnowledge)).as("关系行复制父级属主").isEqualTo(tenantA);
    }

    // ── 4. 防护分层：缺谓词/缺上下文 ─────────────────────────────────────

    @Test
    @DisplayName("Guard enforce：无 tenant_id 谓词的 SELECT 直接拒绝（宁可红不放行）")
    void missingTenantPredicateSelectRejectedByGuard() {
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long aTag = tagIdOf(tenantA, 1);
        long kbA = kbIdOf(tenantA);
        seedKnowledge(tenantA, aKnowledge, kbA, "A的知识");
        seedTag(tenantA, aTag, kbA, "A的标签");

        asTenant((long) tenantA, () -> {
            // knowledge_tag_relations 属分类的 authoritativeParent 面（probeRegistry=false）：
            // 无谓词 SELECT 过本守卫，由 RLS 兜底——只见 A 自己的关系行
            assertThat(tagMapper.insertRelation(aKnowledge, aTag, tenantA)).isEqualTo(1);
            assertThat(tagMapper.selectTagsWithKnowledgeId(List.of(aKnowledge)))
                    .extracting(KnowledgeTag::getId).containsExactly(aTag);
            // 声称带租户参数但 SQL 不使用的语句（tenantId 形参被忽略）——off+enforce 下拒绝：
            // 表在分类里 probeRegistry=true，产线靠 tenant-line auto 改写兜住
            assertThatThrownBy(() -> tagMapper.selectByTenantAndIds(tenantA, List.of(aTag)))
                    .as("selectByTenantAndIds：tenantId 参数未进 SQL")
                    .hasStackTraceContaining("未带 tenant_id 谓词");
            assertThatThrownBy(() -> tagMapper.selectByTenantAndSeqId(tenantA, 1L))
                    .as("selectByTenantAndSeqId：tenantId 参数未进 SQL")
                    .hasStackTraceContaining("未带 tenant_id 谓词");
            assertThatThrownBy(() -> tagMapper.selectByTenantKbAndName(tenantA, kbA, "A的标签"))
                    .as("selectByTenantKbAndName：tenantId 参数未进 SQL")
                    .hasStackTraceContaining("未带 tenant_id 谓词");
            assertThatThrownBy(() -> tagMapper.listByKB(tenantA, kbA, 10, 0))
                    .as("listByKB：tenantId 参数未进 SQL")
                    .hasStackTraceContaining("未带 tenant_id 谓词");
            assertThat(tagMapper.maxSeqId()).as("白名单内无谓词语句可执行").isGreaterThanOrEqualTo(0);
        });
    }

    @Test
    @DisplayName("缺少租户上下文：带谓词与不带谓词的读取均为空（不暴露租户数据）")
    void missingContextReadsExposeNothing() {
        long aTag = tagIdOf(tenantA, 1);
        long kbA = kbIdOf(tenantA);
        seedTag(tenantA, aTag, kbA, "A的标签");

        // 无 TenantContext（NORMAL 空串 → ragagent_tenant_id() NULL → RLS 全过滤）
        assertThat(tagMapper.selectByTenantAndId(tenantA, aTag)).isNull();
        assertThat(tagMapper.countByKB(tenantA, kbA, null)).isZero();
        // 不带谓词的裸 SELECT 走 JDBC 通道（守卫只管 MyBatis），RLS 兜底同样为空
        assertThat(appJdbc.queryForObject("SELECT count(*) FROM knowledge_tags", Long.class))
                .isZero();
        assertThat(appJdbc.queryForObject(
                "SELECT count(*) FROM knowledge_tags WHERE id = ?", Long.class, aTag)).isZero();
    }

    // ── 5. 引用统计不混租户 ──────────────────────────────────────────────

    @Test
    @DisplayName("引用统计按租户隔离：A/B 同形数据互不可见，批量含缺失与跨租户 id")
    void referenceCountsIsolatedPerTenant() {
        long kbA = kbIdOf(tenantA);
        long kbB = kbIdOf(tenantB);
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long bKnowledge = knowledgeIdOf(tenantB, 1);
        long aTag = tagIdOf(tenantA, 1);
        long bTag = tagIdOf(tenantB, 1);
        long missingTag = tagIdOf(tenantA, 50);
        seedTag(tenantA, aTag, kbA, "A的标签");
        seedTag(tenantB, bTag, kbB, "B的标签");
        seedKnowledge(tenantA, aKnowledge, kbA, "A的知识");
        seedKnowledge(tenantB, bKnowledge, kbB, "B的知识");
        asTenant((long) tenantA, () -> assertThat(tagMapper.insertRelation(aKnowledge, aTag, tenantA)).isEqualTo(1));
        asTenant((long) tenantB, () -> assertThat(tagMapper.insertRelation(bKnowledge, bTag, tenantB)).isEqualTo(1));
        seedChunkWithTag(tenantA, chunkIdOf(tenantA, 1), kbA, aKnowledge, aTag);
        seedChunkWithTag(tenantB, chunkIdOf(tenantB, 1), kbB, bKnowledge, bTag);

        asTenant((long) tenantA, () -> {
            assertThat(tagMapper.countKnowledgeRefs(tenantA, kbA, aTag)).isEqualTo(1);
            assertThat(tagMapper.countChunkRefs(tenantA, kbA, aTag)).isEqualTo(1);
            // 跨租户 id 在 A 上下文下不可见
            assertThat(tagMapper.countKnowledgeRefs(tenantA, kbA, bTag)).isZero();
            assertThat(tagMapper.countChunkRefs(tenantA, kbA, bTag)).isZero();
            // 批量：含无引用、缺失、跨租户 id —— 只返回 A 自己有引用的行
            List<KnowledgeTagMapper.TagCountRow> knowledgeBatch =
                    tagMapper.batchCountKnowledgeRefs(tenantA, kbA, List.of(aTag, bTag, missingTag));
            assertThat(knowledgeBatch).hasSize(1);
            assertThat(knowledgeBatch.get(0).getTagId()).isEqualTo(aTag);
            assertThat(knowledgeBatch.get(0).getCnt()).isEqualTo(1);
            assertThat(tagMapper.batchCountChunkRefs(tenantA, kbA, List.of(aTag, bTag))).hasSize(1);
        });
        asTenant((long) tenantB, () -> {
            assertThat(tagMapper.countKnowledgeRefs(tenantB, kbB, bTag)).isEqualTo(1);
            assertThat(tagMapper.countKnowledgeRefs(tenantB, kbB, aTag)).isZero();
            assertThat(tagMapper.countChunkRefs(tenantB, kbB, aTag)).isZero();
        });
    }

    @Test
    @DisplayName("软删过滤：软删的知识/Chunk 不计入引用计数（真实 PostgreSQL 断言）")
    void softDeletedRowsAreExcludedFromReferenceCounts() {
        long kbA = kbIdOf(tenantA);
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long aKnowledgeSoftDeleted = knowledgeIdOf(tenantA, 2);
        long aTag = tagIdOf(tenantA, 1);
        long chunkLive = chunkIdOf(tenantA, 1);
        long chunkSoftDeleted = chunkIdOf(tenantA, 2);
        seedTag(tenantA, aTag, kbA, "A的标签");
        seedKnowledge(tenantA, aKnowledge, kbA, "A的知识");
        seedKnowledge(tenantA, aKnowledgeSoftDeleted, kbA, "A的软删知识");
        seedChunkWithTag(tenantA, chunkLive, kbA, aKnowledge, aTag);
        seedChunkWithTag(tenantA, chunkSoftDeleted, kbA, aKnowledge, aTag);
        asTenant((long) tenantA, () -> assertThat(tagMapper.insertRelation(aKnowledge, aTag, tenantA)).isEqualTo(1));
        // 一条关系挂在软删知识上；一个 chunk 打软删标记
        asTenant((long) tenantA, () -> assertThat(
                tagMapper.insertRelation(aKnowledgeSoftDeleted, aTag, tenantA)).isEqualTo(1));
        adminJdbc.update("UPDATE knowledges SET deleted_at = now() WHERE id = ?", aKnowledgeSoftDeleted);
        adminJdbc.update("UPDATE chunks SET deleted_at = now() WHERE id = ?", chunkSoftDeleted);

        asTenant((long) tenantA, () -> {
            assertThat(tagMapper.countKnowledgeRefs(tenantA, kbA, aTag))
                    .as("软删知识的关系不计入").isEqualTo(1);
            assertThat(tagMapper.countChunkRefs(tenantA, kbA, aTag))
                    .as("软删 chunk 不计入").isEqualTo(1);
            List<KnowledgeTagMapper.TagCountRow> batch =
                    tagMapper.batchCountChunkRefs(tenantA, kbA, List.of(aTag));
            assertThat(batch).hasSize(1);
            assertThat(batch.get(0).getCnt()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("Repository 直测 countReferences：零引用/仅知识/仅 Chunk/双类同时存在四种形态")
    void repositoryCountReferencesCoversAllReferenceShapes() {
        long kbA = kbIdOf(tenantA);
        long tagZero = tagIdOf(tenantA, 1);
        long tagKnowledgeOnly = tagIdOf(tenantA, 2);
        long tagChunkOnly = tagIdOf(tenantA, 3);
        long tagBoth = tagIdOf(tenantA, 4);
        long knowledgeKo = knowledgeIdOf(tenantA, 1);
        long knowledgeB1 = knowledgeIdOf(tenantA, 2);
        long knowledgeB2 = knowledgeIdOf(tenantA, 3);
        seedTag(tenantA, tagZero, kbA, "零引用标签");
        seedTag(tenantA, tagKnowledgeOnly, kbA, "仅知识标签");
        seedTag(tenantA, tagChunkOnly, kbA, "仅Chunk标签");
        seedTag(tenantA, tagBoth, kbA, "双类标签");
        seedKnowledge(tenantA, knowledgeKo, kbA, "知识-only 的知识");
        seedKnowledge(tenantA, knowledgeB1, kbA, "双类知识1");
        seedKnowledge(tenantA, knowledgeB2, kbA, "双类知识2");
        asTenant((long) tenantA, () -> {
            assertThat(tagMapper.insertRelation(knowledgeKo, tagKnowledgeOnly, tenantA)).isEqualTo(1);
            assertThat(tagMapper.insertRelation(knowledgeB1, tagBoth, tenantA)).isEqualTo(1);
            assertThat(tagMapper.insertRelation(knowledgeB2, tagBoth, tenantA)).isEqualTo(1);
        });
        seedChunkWithTag(tenantA, chunkIdOf(tenantA, 1), kbA, knowledgeKo, tagChunkOnly);
        seedChunkWithTag(tenantA, chunkIdOf(tenantA, 2), kbA, knowledgeB1, tagBoth);

        asTenant((long) tenantA, () -> {
            KnowledgeTagReferenceCount zero =
                    tagRepository.countReferences(tenantA, kbA, tagZero);
            assertThat(zero.knowledgeCount()).as("零引用：知识侧").isZero();
            assertThat(zero.chunkCount()).as("零引用：Chunk 侧").isZero();
            assertThat(zero.hasAnyReference()).as("零引用：删除保护判据").isFalse();

            KnowledgeTagReferenceCount knowledgeOnly =
                    tagRepository.countReferences(tenantA, kbA, tagKnowledgeOnly);
            assertThat(knowledgeOnly.knowledgeCount()).isEqualTo(1);
            assertThat(knowledgeOnly.chunkCount()).isZero();
            assertThat(knowledgeOnly.hasAnyReference()).isTrue();

            KnowledgeTagReferenceCount chunkOnly =
                    tagRepository.countReferences(tenantA, kbA, tagChunkOnly);
            assertThat(chunkOnly.knowledgeCount()).isZero();
            assertThat(chunkOnly.chunkCount()).isEqualTo(1);
            assertThat(chunkOnly.hasAnyReference()).isTrue();

            KnowledgeTagReferenceCount both =
                    tagRepository.countReferences(tenantA, kbA, tagBoth);
            assertThat(both.knowledgeCount()).as("双类：2 条知识关系").isEqualTo(2);
            assertThat(both.chunkCount()).as("双类：1 个 Chunk").isEqualTo(1);
        });
    }

    @Test
    @DisplayName("Repository 直测 batchCountReferences：知识+Chunk 合并进同一值对象，缺失/跨租户/无引用补零值")
    void repositoryBatchCountReferencesMergesAndZeroFills() {
        long kbA = kbIdOf(tenantA);
        long kbB = kbIdOf(tenantB);
        long tagBoth = tagIdOf(tenantA, 1);
        long tagKnowledgeOnly = tagIdOf(tenantA, 2);
        long tagZero = tagIdOf(tenantA, 3);
        long bTag = tagIdOf(tenantB, 1);
        long missingTag = tagIdOf(tenantA, 50);
        long knowledgeBoth = knowledgeIdOf(tenantA, 1);
        long knowledgeKo = knowledgeIdOf(tenantA, 2);
        long bKnowledge = knowledgeIdOf(tenantB, 1);
        seedTag(tenantA, tagBoth, kbA, "双类标签");
        seedTag(tenantA, tagKnowledgeOnly, kbA, "仅知识标签");
        seedTag(tenantA, tagZero, kbA, "已存在但零引用标签");
        seedTag(tenantB, bTag, kbB, "B的标签");
        seedKnowledge(tenantA, knowledgeBoth, kbA, "双类知识");
        seedKnowledge(tenantA, knowledgeKo, kbA, "知识-only 的知识");
        seedKnowledge(tenantB, bKnowledge, kbB, "B的知识");
        asTenant((long) tenantA, () -> {
            assertThat(tagMapper.insertRelation(knowledgeBoth, tagBoth, tenantA)).isEqualTo(1);
            assertThat(tagMapper.insertRelation(knowledgeKo, tagKnowledgeOnly, tenantA)).isEqualTo(1);
        });
        asTenant((long) tenantB, () ->
                assertThat(tagMapper.insertRelation(bKnowledge, bTag, tenantB)).isEqualTo(1));
        seedChunkWithTag(tenantA, chunkIdOf(tenantA, 1), kbA, knowledgeBoth, tagBoth);
        seedChunkWithTag(tenantB, chunkIdOf(tenantB, 1), kbB, bKnowledge, bTag);

        asTenant((long) tenantA, () -> {
            Map<Long, KnowledgeTagReferenceCount> batch = tagRepository.batchCountReferences(
                    tenantA, kbA, List.of(tagBoth, tagKnowledgeOnly, tagZero, missingTag, bTag));
            assertThat(batch.keySet()).as("入参每个 id 都有键")
                    .containsExactlyInAnyOrder(tagBoth, tagKnowledgeOnly, tagZero,
                            missingTag, bTag);
            assertThat(batch.get(tagBoth).knowledgeCount()).as("知识侧计数").isEqualTo(1);
            assertThat(batch.get(tagBoth).chunkCount()).as("Chunk 侧计数").isEqualTo(1);
            assertThat(batch.get(tagKnowledgeOnly)).isEqualTo(
                    new KnowledgeTagReferenceCount(1, 0));
            assertThat(batch.get(tagZero)).as("库中已存在但零引用的标签补零值而非 null")
                    .isNotNull().isEqualTo(KnowledgeTagReferenceCount.ZERO);
            assertThat(batch.get(missingTag)).as("缺失 id 补零值而非 null")
                    .isEqualTo(KnowledgeTagReferenceCount.ZERO);
            assertThat(batch.get(bTag)).as("跨租户 id 补零值而非 null")
                    .isEqualTo(KnowledgeTagReferenceCount.ZERO);

            // 重复 id 的 Map 键行为：去重为单键，计数不受重复入参影响
            Map<Long, KnowledgeTagReferenceCount> duplicated = tagRepository.batchCountReferences(
                    tenantA, kbA, List.of(tagBoth, tagBoth));
            assertThat(duplicated).as("重复入参收敛为单键").hasSize(1);
            assertThat(duplicated.get(tagBoth).knowledgeCount()).isEqualTo(1);
            assertThat(duplicated.get(tagBoth).chunkCount()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("Repository 直测引用统计隔离：A/B 共用同一 kbId，跨租户 tag 计数仍为零（防假阳性）")
    void repositoryReferenceCountsSameKbCrossTenantIsolated() {
        long sharedKb = tenantA * 1000L + 7;
        long aTag = tagIdOf(tenantA, 1);
        long bTag = tagIdOf(tenantB, 1);
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long bKnowledge = knowledgeIdOf(tenantB, 1);
        seedTag(tenantA, aTag, sharedKb, "A的标签");
        seedTag(tenantB, bTag, sharedKb, "B的标签");
        seedKnowledge(tenantA, aKnowledge, sharedKb, "A的知识");
        seedKnowledge(tenantB, bKnowledge, sharedKb, "B的知识");
        asTenant((long) tenantA, () ->
                assertThat(tagMapper.insertRelation(aKnowledge, aTag, tenantA)).isEqualTo(1));
        asTenant((long) tenantB, () ->
                assertThat(tagMapper.insertRelation(bKnowledge, bTag, tenantB)).isEqualTo(1));
        seedChunkWithTag(tenantA, chunkIdOf(tenantA, 1), sharedKb, aKnowledge, aTag);
        seedChunkWithTag(tenantB, chunkIdOf(tenantB, 1), sharedKb, bKnowledge, bTag);

        asTenant((long) tenantA, () -> {
            assertThat(tagRepository.countReferences(tenantA, sharedKb, aTag))
                    .isEqualTo(new KnowledgeTagReferenceCount(1, 1));
            assertThat(tagRepository.countReferences(tenantA, sharedKb, bTag))
                    .as("同 kbId 下 B 的 tag 对 A 不可见").isEqualTo(KnowledgeTagReferenceCount.ZERO);
            Map<Long, KnowledgeTagReferenceCount> batch = tagRepository.batchCountReferences(
                    tenantA, sharedKb, List.of(aTag, bTag));
            assertThat(batch.get(aTag)).isEqualTo(new KnowledgeTagReferenceCount(1, 1));
            assertThat(batch.get(bTag)).isEqualTo(KnowledgeTagReferenceCount.ZERO);
        });
        asTenant((long) tenantB, () -> {
            assertThat(tagRepository.countReferences(tenantB, sharedKb, bTag))
                    .isEqualTo(new KnowledgeTagReferenceCount(1, 1));
            assertThat(tagRepository.countReferences(tenantB, sharedKb, aTag))
                    .as("同 kbId 下 A 的 tag 对 B 不可见").isEqualTo(KnowledgeTagReferenceCount.ZERO);
        });
    }

    @Test
    @DisplayName("Repository 直测软删排除：软删知识/Chunk 不计入；仅剩软删引用的标签计零（可删除形态）")
    void repositoryReferenceCountsExcludeSoftDeletedRows() {
        long kbA = kbIdOf(tenantA);
        long aTag = tagIdOf(tenantA, 1);
        long ghostTag = tagIdOf(tenantA, 2);
        long liveKnowledge = knowledgeIdOf(tenantA, 1);
        long softDeletedKnowledge = knowledgeIdOf(tenantA, 2);
        long ghostKnowledge = knowledgeIdOf(tenantA, 3);
        long chunkLive = chunkIdOf(tenantA, 1);
        long chunkSoftDeleted = chunkIdOf(tenantA, 2);
        long chunkGhost = chunkIdOf(tenantA, 3);
        seedTag(tenantA, aTag, kbA, "A的标签");
        seedTag(tenantA, ghostTag, kbA, "只剩软删引用的标签");
        seedKnowledge(tenantA, liveKnowledge, kbA, "存活知识");
        seedKnowledge(tenantA, softDeletedKnowledge, kbA, "软删知识");
        seedKnowledge(tenantA, ghostKnowledge, kbA, "幽灵标签的知识");
        asTenant((long) tenantA, () -> {
            assertThat(tagMapper.insertRelation(liveKnowledge, aTag, tenantA)).isEqualTo(1);
            assertThat(tagMapper.insertRelation(softDeletedKnowledge, aTag, tenantA)).isEqualTo(1);
            assertThat(tagMapper.insertRelation(ghostKnowledge, ghostTag, tenantA)).isEqualTo(1);
        });
        seedChunkWithTag(tenantA, chunkLive, kbA, liveKnowledge, aTag);
        seedChunkWithTag(tenantA, chunkSoftDeleted, kbA, liveKnowledge, aTag);
        seedChunkWithTag(tenantA, chunkGhost, kbA, ghostKnowledge, ghostTag);
        adminJdbc.update("UPDATE knowledges SET deleted_at = now() WHERE id IN (?, ?)",
                softDeletedKnowledge, ghostKnowledge);
        adminJdbc.update("UPDATE chunks SET deleted_at = now() WHERE id IN (?, ?)",
                chunkSoftDeleted, chunkGhost);

        asTenant((long) tenantA, () -> {
            KnowledgeTagReferenceCount mixed = tagRepository.countReferences(tenantA, kbA, aTag);
            assertThat(mixed.knowledgeCount()).as("软删知识的关系不计入").isEqualTo(1);
            assertThat(mixed.chunkCount()).as("软删 Chunk 不计入").isEqualTo(1);
            Map<Long, KnowledgeTagReferenceCount> batch = tagRepository.batchCountReferences(
                    tenantA, kbA, List.of(aTag, ghostTag));
            assertThat(batch.get(aTag)).isEqualTo(new KnowledgeTagReferenceCount(1, 1));
            assertThat(batch.get(ghostTag)).as("仅剩软删引用 → 零值（删除保护放行形态）")
                    .isEqualTo(KnowledgeTagReferenceCount.ZERO);
            assertThat(tagRepository.countReferences(tenantA, kbA, ghostTag).hasAnyReference()).isFalse();
        });
    }

    @Test
    @DisplayName("关系行只对属主租户可见（A 写入，B 读不到）")
    void relationRowsVisibleOnlyToOwner() {
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long aTag = tagIdOf(tenantA, 1);
        long kbA = kbIdOf(tenantA);
        seedKnowledge(tenantA, aKnowledge, kbA, "A的知识");
        seedTag(tenantA, aTag, kbA, "A的标签");
        asTenant((long) tenantA, () -> {
            assertThat(tagMapper.insertRelation(aKnowledge, aTag, tenantA)).isEqualTo(1);
            assertThat(appJdbc.queryForObject(
                    "SELECT count(*) FROM knowledge_tag_relations WHERE knowledge_id = ?",
                    Long.class, aKnowledge)).as("属主视角").isEqualTo(1);
        });
        asTenant((long) tenantB, () -> assertThat(appJdbc.queryForObject(
                "SELECT count(*) FROM knowledge_tag_relations WHERE knowledge_id = ?",
                Long.class, aKnowledge)).as("邻租户视角").isZero());
        assertThat(appJdbc.queryForObject(
                "SELECT count(*) FROM knowledge_tag_relations WHERE knowledge_id = ?",
                Long.class, aKnowledge)).as("无上下文视角").isZero();
    }

    // ── 6. 主体表 / 共享目录 / system-only / 系统通道 ────────────────────

    @Test
    @DisplayName("主体表 tenants：A 只见自己；插入他租户主体被拒；系统通道全量")
    void tenantsSubjectTablePolicy() {
        int unclaimedTenant = TENANT_SEQ.incrementAndGet();
        asTenant((long) tenantA, () -> {
            List<Integer> visible = appJdbc.queryForList("SELECT id FROM tenants", Integer.class);
            assertThat(visible).as("A 视角只含自己的主体").containsExactly(tenantA);

            assertThatThrownBy(() -> appJdbc.update(
                    "INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')",
                    unclaimedTenant, "冒名"))
                    .as("以 A 上下文写入他租户主体")
                    .hasStackTraceContaining("row-level security");
        });
        TenantSystemScope.run("it-isolation", () -> {
            List<Integer> visible = appJdbc.queryForList("SELECT id FROM tenants", Integer.class);
            assertThat(visible).contains(tenantA, tenantB);
        });
    }

    @Test
    @DisplayName("共享目录 custom_agents：内置行全租户可见；改删内置被拒；属主写非内置放行")
    void sharedCatalogBehavior() {
        String builtinId = "it-agent-builtin-" + tenantA;
        String aAgentId = "it-agent-a-" + tenantA;
        String bAgentId = "it-agent-b-" + tenantB;
        // custom_agents.tenant_id NOT NULL：内置行同样带属主租户，靠 is_builtin 放宽读
        adminJdbc.update("""
                INSERT INTO custom_agents (id, tenant_id, name, is_builtin, config) VALUES (?, ?, ?, true, '{}')
                """, builtinId, tenantA, "内置Agent");
        adminJdbc.update("""
                INSERT INTO custom_agents (id, tenant_id, name, is_builtin, config) VALUES (?, ?, ?, false, '{}')
                """, aAgentId, tenantA, "A的Agent");
        adminJdbc.update("""
                INSERT INTO custom_agents (id, tenant_id, name, is_builtin, config) VALUES (?, ?, ?, false, '{}')
                """, bAgentId, tenantB, "B的Agent");

        asTenant((long) tenantB, () -> {
            List<String> visible = appJdbc.queryForList(
                    "SELECT id FROM custom_agents ORDER BY id", String.class);
            assertThat(visible).as("B 视角：内置行仍可见（共享目录读）")
                    .contains(builtinId, bAgentId).doesNotContain(aAgentId);
        });
        asTenant((long) tenantA, () -> {
            assertThatThrownBy(() -> appJdbc.update("""
                    INSERT INTO custom_agents (id, tenant_id, name, is_builtin, config) VALUES (?, ?, ?, true, '{}')
                    """, "it-agent-fake-" + tenantA, tenantA, "伪内置"))
                    .as("租户身份写内置行").hasStackTraceContaining("row-level security");
            assertThat(appJdbc.update(
                    "UPDATE custom_agents SET name = '改内置' WHERE id = ?", builtinId))
                    .as("A 上下文改内置行").isZero();
            assertThat(appJdbc.update(
                    "UPDATE custom_agents SET name = 'A改名' WHERE id = ?", aAgentId)).isEqualTo(1);
        });
        assertThat(adminJdbc.queryForObject(
                "SELECT name FROM custom_agents WHERE id = ?", String.class, builtinId))
                .as("内置行未被改动").isEqualTo("内置Agent");
    }

    @Test
    @DisplayName("system-only 表（users）：租户上下文不可见，仅系统通道可达")
    void systemOnlyTablesReachableOnlyViaSystemScope() {
        String userId = "it-user-" + tenantA;
        adminJdbc.update("""
                INSERT INTO users (id, username, email, password_hash, tenant_id)
                VALUES (?, 'it-user', ?, 'it-hash', ?)
                """, userId, "it-user-" + tenantA + "@it.local", tenantA);

        assertThat(appJdbc.queryForObject(
                "SELECT count(*) FROM users WHERE id = ?", Long.class, userId)).isZero();
        asTenant((long) tenantA, () -> assertThat(appJdbc.queryForObject(
                "SELECT count(*) FROM users WHERE id = ?", Long.class, userId)).isZero());
        TenantSystemScope.run("it-isolation", () -> assertThat(appJdbc.queryForObject(
                "SELECT count(*) FROM users WHERE id = ?", Long.class, userId)).isEqualTo(1));
    }

    // ── 7. 工具角色（ragagent_tool）能力单独验证 ─────────────────────────

    @Test
    @DisplayName("工具角色：只读三表且受 RLS 限租户；无写权限；不享受系统通道")
    void toolRoleCapabilities() throws Exception {
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long bKnowledge = knowledgeIdOf(tenantB, 1);
        long kbA = kbIdOf(tenantA);
        long kbB = kbIdOf(tenantB);
        seedKnowledge(tenantA, aKnowledge, kbA, "A的知识");
        seedKnowledge(tenantB, bKnowledge, kbB, "B的知识");

        try (Connection connection = DriverManager.getConnection(
                PostgresTenantIsolationInfra.start().getJdbcUrl(),
                PostgresTenantIsolationInfra.TOOL_USER,
                PostgresTenantIsolationInfra.TOOL_PASSWORD)) {
            try (var st = connection.createStatement()) {
                st.execute("SELECT set_config('app.tenant_id', '" + tenantA + "', false)");
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledges")) {
                    rs.next();
                    assertThat(rs.getLong(1)).as("工具角色租户视角").isEqualTo(1);
                }
                st.execute("SELECT set_config('app.tenant_id', '" + tenantB + "', false)");
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledges")) {
                    rs.next();
                    assertThat(rs.getLong(1)).isEqualTo(1);
                }
                // 工具角色不在 ragagent_system_scope 名单：即便设 system 哨兵也不放大
                st.execute("SELECT set_config('app.tenant_id', 'system', false)");
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledges")) {
                    rs.next();
                    assertThat(rs.getLong(1)).as("工具角色无系统通道").isZero();
                }
            }
            assertThatThrownBy(() -> {
                try (var ps = connection.prepareStatement(
                        "INSERT INTO chunks (id, tenant_id, knowledge_base_id, knowledge_id, content, "
                                + "chunk_index, start_at, end_at) VALUES (?, ?, ?, ?, 'x', 0, 0, 1)")) {
                    ps.setLong(1, chunkIdOf(tenantA, 900));
                    ps.setInt(2, tenantA);
                    ps.setLong(3, kbA);
                    ps.setLong(4, aKnowledge);
                    ps.executeUpdate();
                }
            }).as("工具角色无写权限").hasMessageContaining("permission denied");
        }
        try (Connection connection = DriverManager.getConnection(
                PostgresTenantIsolationInfra.start().getJdbcUrl(),
                PostgresTenantIsolationInfra.TOOL_USER,
                PostgresTenantIsolationInfra.TOOL_PASSWORD);
             var st = connection.createStatement()) {
            assertThatThrownBy(() -> st.executeQuery("SELECT count(*) FROM knowledge_tags"))
                    .as("工具角色只能读三张白名单表").hasMessageContaining("permission denied");
        }
    }

    private static KnowledgeTag newTag(long id, Long tenantId, long kbId, String name) {
        KnowledgeTag tag = new KnowledgeTag();
        tag.setId(id);
        tag.setTenantId(tenantId);
        tag.setKnowledgeBaseId(kbId);
        tag.setName(name);
        tag.setSortOrder(0);
        tag.setCreatedAt(OffsetDateTime.now());
        tag.setUpdatedAt(OffsetDateTime.now());
        return tag;
    }
}
