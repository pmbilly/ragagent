package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.ragagent.config.MybatisPlusConfig;
import com.ragagent.config.TenantDataSourceWiring;
import com.ragagent.framework.persistence.TenantSystemScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.mapper.GrepChunkMapper;
import com.ragagent.knowledge.mapper.KnowledgeTagMapper;
import com.ragagent.knowledge.mapper.row.GrepKbScope;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeBaseTenantResolverAdapter;
import com.ragagent.model.domain.Model;
import com.ragagent.model.mapper.ModelMapper;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.retrieval.api.IndexRow;
import com.ragagent.retrieval.engine.VectorStoreService;
import com.ragagent.storage.domain.StorageBackend;
import com.ragagent.storage.mapper.StorageBackendMapper;
import com.ragagent.vectorstore.domain.VectorStore;
import com.ragagent.vectorstore.repository.VectorStoreRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * tenant-line {@code auto}（application.yml 出厂缺省）下的真实链路验证。
 *
 * <p>与主隔离测试（{@code off + enforce}）互补：auto 档 TenantLine 在 Guard 之前改写 SQL
 * ——没有手写谓词的语句也先被注入 {@code tenant_id} 再过 Guard（这正是
 * {@code selectTagsWithKnowledgeId} 等语句在产线可执行的原因）；缺上下文的普通查询
 * 直接抛错不放行。两档组合合起来给出「现有默认链路」的完整证据。</p>
 */
@SpringBootTest(classes = PostgresTenantLineAutoIT.ItConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class PostgresTenantLineAutoIT {

    @Configuration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            JdbcTemplateAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class})
    @Import({TenantDataSourceWiring.class, MybatisPlusConfig.class,
            KnowledgeBaseRepository.class, KnowledgeBaseTenantResolverAdapter.class,
            VectorStoreService.class, VectorStoreRepository.class})
    @MapperScan({"com.ragagent.knowledge.mapper", "com.ragagent.model.mapper",
            "com.ragagent.favorite.mapper", "com.ragagent.vectorstore.mapper",
            "com.ragagent.storage.mapper"})
    static class ItConfig {
    }

    @Autowired
    private DataSource dataSource;
    @Autowired
    private KnowledgeTagMapper tagMapper;
    @Autowired
    private ModelMapper modelMapper;
    @Autowired
    private com.ragagent.favorite.mapper.UserResourceFavoriteMapper favoriteMapper;
    @Autowired
    private VectorStoreService vectorStoreService;
    @Autowired
    private VectorStoreRepository vectorStoreRepository;
    @Autowired
    private StorageBackendMapper storageBackendMapper;
    @Autowired
    private GrepChunkMapper grepChunkMapper;

    private static final AtomicInteger TENANT_SEQ = new AtomicInteger(9700);

    private int tenantA;
    private int tenantB;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        var pg = PostgresTenantIsolationInfra.start();
        registry.add("spring.datasource.url", () -> PostgresTenantIsolationInfra.appJdbcUrl(pg));
        registry.add("spring.datasource.username", () -> PostgresTenantIsolationInfra.APP_USER);
        registry.add("spring.datasource.password", () -> PostgresTenantIsolationInfra.APP_PASSWORD);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "false");
        // 出厂缺省组合（application.yml 无 env 时）：tenant-line auto + Guard enforce
        registry.add("ragagent.persistence.tenant-line", () -> "auto");
        registry.add("ragagent.persistence.soft-delete-guard", () -> "enforce");
    }

    @BeforeAll
    static void startInfra() {
        PostgresTenantIsolationInfra.start();
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("auto 档：缺租户上下文的普通查询直接抛错（不放行）")
    void missingContextNormalQueryThrows() {
        tenantA = TENANT_SEQ.incrementAndGet();
        long aTag = tagIdOf(tenantA, 1);
        long kbA = kbIdOf(tenantA);
        var admin = adminJdbc();
        admin.update("""
                INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')
                """, tenantA, "it-auto-tenant");
        admin.update("""
                INSERT INTO knowledge_tags (id, tenant_id, knowledge_base_id, name, sort_order)
                VALUES (?, ?, ?, 'auto标签', 0)
                """, aTag, tenantA, kbA);

        assertThatThrownBy(() -> tagMapper.selectByTenantAndId(tenantA, aTag))
                .as("无 TenantContext 时 TenantLine 拒绝注入")
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("缺少租户上下文");
    }

    @Test
    @DisplayName("auto 档：无手写谓词的语句被改写注入租户条件后可执行，且跨租户不可见")
    void rewrittenStatementsStayTenantScoped() {
        tenantA = TENANT_SEQ.incrementAndGet();
        tenantB = TENANT_SEQ.incrementAndGet();
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long aTag = tagIdOf(tenantA, 1);
        long bTag = tagIdOf(tenantB, 1);
        long kbA = kbIdOf(tenantA);
        var admin = adminJdbc();
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", tenantA, "t-a");
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", tenantB, "t-b");
        admin.update("""
                INSERT INTO knowledges (id, tenant_id, knowledge_base_id, type, title, source)
                VALUES (?, ?, ?, 'text', 'A知识', 'it://seed')
                """, aKnowledge, tenantA, kbA);
        admin.update("""
                INSERT INTO knowledge_tags (id, tenant_id, knowledge_base_id, name, sort_order)
                VALUES (?, ?, ?, 'A标签', 0)
                """, aTag, tenantA, kbA);
        admin.update("""
                INSERT INTO knowledge_tags (id, tenant_id, knowledge_base_id, name, sort_order)
                VALUES (?, ?, ?, 'B标签', 0)
                """, bTag, tenantB, kbIdOf(tenantB));
        admin.update("""
                INSERT INTO knowledge_tag_relations (knowledge_id, tag_id, tenant_id)
                VALUES (?, ?, ?)
                """, aKnowledge, aTag, tenantA);

        TenantContext.set((long) tenantA, null, null, false, null, false);
        try {
            // 无手写谓词语句：TenantLine 先注入 tenant_id，Guard 随之放行
            List<KnowledgeTag> tags = tagMapper.selectTagsWithKnowledgeId(List.of(aKnowledge));
            assertThat(tags).extracting(KnowledgeTag::getId).containsExactly(aTag);
            // 跨租户 id 被注入条件过滤（而非仅靠 RLS）
            assertThat(tagMapper.selectTagsWithKnowledgeId(List.of(aKnowledge))
                    .stream().map(KnowledgeTag::getId)).doesNotContain(bTag);
            assertThat(tagMapper.maxSeqId()).as("白名单语句不受影响").isGreaterThanOrEqualTo(0);
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    @DisplayName("auto 档：JOIN ON 谓词/参数未进 SQL 的语句经改写后租户安全（产线配置的证据面）")
    void joinOnAndUnusedParamStatementsStayTenantScoped() {
        int tenantA = TENANT_SEQ.incrementAndGet();
        int tenantB = TENANT_SEQ.incrementAndGet();
        long kbA = kbIdOf(tenantA);
        long aKnowledge = knowledgeIdOf(tenantA, 1);
        long aTag = tagIdOf(tenantA, 1);
        long bTag = tagIdOf(tenantB, 1);
        long missingTag = tagIdOf(tenantA, 50);
        var admin = adminJdbc();
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", tenantA, "t-a");
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", tenantB, "t-b");
        admin.update("""
                INSERT INTO knowledges (id, tenant_id, knowledge_base_id, type, title, source)
                VALUES (?, ?, ?, 'text', 'A知识', 'it://seed')
                """, aKnowledge, tenantA, kbA);
        admin.update("""
                INSERT INTO knowledge_tags (id, tenant_id, knowledge_base_id, name, sort_order)
                VALUES (?, ?, ?, 'A标签', 0)
                """, aTag, tenantA, kbA);
        admin.update("""
                INSERT INTO knowledge_tags (id, tenant_id, knowledge_base_id, name, sort_order)
                VALUES (?, ?, ?, 'B标签', 0)
                """, bTag, tenantB, kbIdOf(tenantB));
        admin.update("""
                INSERT INTO knowledge_tag_relations (knowledge_id, tag_id, tenant_id)
                VALUES (?, ?, ?)
                """, aKnowledge, aTag, tenantA);

        TenantContext.set((long) tenantA, null, null, false, null, false);
        try {
            // tenantId 形参未进 SQL 的语句：改写注入后按上下文过滤（列表只见 A 的行）
            assertThat(tagMapper.listByKB(tenantA, kbA, 10, 0))
                    .extracting(KnowledgeTag::getId).containsExactly(aTag);
            // JOIN ON 里的 tenant 谓词 + 改写注入：计数只算 A 的知识
            assertThat(tagMapper.countKnowledgeRefs(tenantA, kbA, aTag)).isEqualTo(1);
            assertThat(tagMapper.countKnowledgeRefs(tenantA, kbA, bTag)).isZero();
            var batch = tagMapper.batchCountKnowledgeRefs(tenantA, kbA,
                    List.of(aTag, bTag, missingTag));
            assertThat(batch).hasSize(1);
            assertThat(batch.get(0).getTagId()).isEqualTo(aTag);
            assertThat(batch.get(0).getCnt()).isEqualTo(1);
        } finally {
            TenantContext.clear();
        }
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

    private JdbcTemplate adminJdbc() {
        var pg = PostgresTenantIsolationInfra.start();
        return new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(),
                PostgresTenantIsolationInfra.ADMIN_USER, PostgresTenantIsolationInfra.ADMIN_PASSWORD));
    }

    @Test
    @DisplayName("auto 档：平台内置模型按 id 读取不被 TenantLine 隐藏（selectWithCursor 白名单）")
    void builtinModelSelectOneStaysVisible() {
        int tenantA = TENANT_SEQ.incrementAndGet();
        long modelId = 2129000000000000000L + tenantA;
        var admin = adminJdbc();
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", tenantA, "t-model");
        admin.update("""
                INSERT INTO models (id, code, tenant_id, name, type, source, parameters, is_builtin)
                VALUES (?, ?, 10000, 'it-builtin', 'KnowledgeQA', 'remote', '{}'::jsonb, TRUE)
                """, modelId, "it-builtin-" + tenantA);

        TenantContext.set((long) tenantA, null, null, false, null, false);
        try {
            Model found = modelMapper.selectOne(new LambdaQueryWrapper<Model>()
                    .eq(Model::getId, modelId)
                    .and(w -> w.eq(Model::getTenantId, tenantA).or().eq(Model::isIsBuiltin, true))
                    .last("LIMIT 1"));
            assertThat(found).as("内置模型必须对任意租户可见").isNotNull();
            assertThat(found.getId()).isEqualTo(modelId);
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    @DisplayName("auto 档：favorite XML 语句经 TenantLine 改写，跨租户 CRUD 不可见/0 行")
    void favoriteXmlCrudUnderAuto() {
        int a = TENANT_SEQ.incrementAndGet();
        int b = TENANT_SEQ.incrementAndGet();
        long resourceA = 880001L;
        long resourceB = 880002L;
        var admin = adminJdbc();
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", a, "it-fav-a");
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", b, "it-fav-b");
        admin.update("""
                INSERT INTO user_resource_favorites (user_id, tenant_id, resource_type, resource_id, created_at)
                VALUES ('xml-pg-probe', ?, 'kb', ?, NOW())
                """, a, resourceA);
        admin.update("""
                INSERT INTO user_resource_favorites (user_id, tenant_id, resource_type, resource_id, created_at)
                VALUES ('xml-pg-probe', ?, 'kb', ?, NOW())
                """, b, resourceB);

        TenantContext.set((long) a, null, null, false, null, false);
        try {
            assertThat(favoriteMapper.list("xml-pg-probe", (long) a, "kb"))
                    .extracting(com.ragagent.favorite.domain.UserResourceFavorite::getResourceId)
                    .containsExactly(resourceA);
            assertThat(favoriteMapper.find("xml-pg-probe", (long) a, "kb", resourceB))
                    .as("跨租户 find 被注入条件与 RLS 双重过滤").isNull();
            assertThat(favoriteMapper.list("xml-pg-probe", (long) b, "kb"))
                    .as("显式参数已不进 SQL：当前租户 A 的行可见（上下文是唯一权威）")
                    .extracting(com.ragagent.favorite.domain.UserResourceFavorite::getResourceId)
                    .containsExactly(resourceA);
            assertThat(favoriteMapper.delete("xml-pg-probe", (long) a, "kb", resourceB))
                    .as("跨租户 delete 命中 0 行").isZero();
            assertThat(favoriteMapper.delete("xml-pg-probe", (long) a, "kb", resourceA)).isEqualTo(1);
            assertThat(favoriteMapper.list("xml-pg-probe", (long) a, "kb")).isEmpty();
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    @DisplayName("auto 档：storage_backends XML 读写被注入租户，跨租户读/写/改/删不可见")
    void storageXmlCrudUnderAuto() {
        int a = TENANT_SEQ.incrementAndGet();
        int b = TENANT_SEQ.incrementAndGet();
        long backA = a * 1000L + 41;
        long backB = b * 1000L + 41;
        var admin = adminJdbc();
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", a, "it-sb-a");
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", b, "it-sb-b");

        TenantContext.set((long) a, null, null, false, null, false);
        try {
            assertThat(storageBackendMapper.create(
                    storageBackend(backA, "it-sb-a", a), "{}")).isEqualTo(1);
            assertThatThrownBy(() -> storageBackendMapper.create(
                    storageBackend(backB, "it-sb-b", b), "{}"))
                    .as("RLS WITH CHECK：上下文 A 不能插入 B 的行")
                    .isInstanceOf(RuntimeException.class);

            assertThat(storageBackendMapper.getById(a, backA)).isNotNull();
            assertThat(storageBackendMapper.getById(a, backB)).isNull();
            assertThat(storageBackendMapper.list(a)).extracting(StorageBackend::getId)
                    .contains(backA).doesNotContain(backB);

            assertThat(storageBackendMapper.update(a, backA, "it-sb-a2", "{}", "disabled",
                    OffsetDateTime.now())).isEqualTo(1);
            assertThat(admin.queryForObject(
                    "SELECT name FROM storage_backends WHERE id = ?", String.class, backA))
                    .isEqualTo("it-sb-a2");
            assertThat(storageBackendMapper.delete(a, backA)).isEqualTo(1);
            assertThat(storageBackendMapper.getById(a, backA)).isNull();
        } finally {
            TenantContext.clear();
        }
    }

    private static StorageBackend storageBackend(long id, String name, long tenantId) {
        StorageBackend row = new StorageBackend();
        row.setId(id);
        row.setTenantId(tenantId);
        row.setName(name);
        row.setProvider("local");
        row.setSource("user");
        row.setStatus("active");
        row.setCreatedAt(OffsetDateTime.now());
        row.setUpdatedAt(OffsetDateTime.now());
        row.setConfig(JsonNodeFactory.instance.objectNode());
        return row;
    }

    @Test
    @DisplayName("auto 档：VectorStoreService 经 retrieval.spi 解析 KB 租户并写 embeddings；跨租户批次拒绝")
    void vectorStoreResolvesTenantThroughSpi() {
        int a = TENANT_SEQ.incrementAndGet();
        int b = TENANT_SEQ.incrementAndGet();
        long kbA = a * 1000L + 1;
        long kbB = b * 1000L + 1;
        long chunkA = a * 1000L + 301;
        var admin = adminJdbc();
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", a, "it-vec-a");
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", b, "it-vec-b");
        admin.update("INSERT INTO knowledge_bases (id, name, tenant_id) VALUES (?, ?, ?)",
                kbA, "it-vec-kb-a", a);
        admin.update("INSERT INTO knowledge_bases (id, name, tenant_id) VALUES (?, ?, ?)",
                kbB, "it-vec-kb-b", b);

        TenantContext.set((long) a, null, null, false, null, false);
        try {
            vectorStoreService.saveIndexRows(
                    List.of(new IndexRow("it-src-" + chunkA, String.valueOf(chunkA),
                            String.valueOf(a * 1000L + 201), String.valueOf(kbA), "it-content", true, "")),
                    List.of(new float[] {1f, 2f, 3f}));
            assertThat(admin.queryForObject(
                    "SELECT count(*) FROM embeddings WHERE knowledge_base_id = ? AND tenant_id = ?",
                    Integer.class, kbA, a))
                    .as("正常写入：embeddings.tenant_id 来自 SPI 解析").isEqualTo(1);

            TenantContext.set((long) b, null, null, false, null, false);
            assertThat(new JdbcTemplate(dataSource).queryForObject(
                    "SELECT count(*) FROM embeddings WHERE knowledge_base_id = ?",
                    Integer.class, kbA))
                    .as("RLS：B 租户看不到 A 的 embeddings").isZero();
        } finally {
            TenantContext.clear();
        }

        assertThatThrownBy(() -> TenantSystemScope.call("it-vector-cross-tenant", () -> {
            vectorStoreService.saveIndexRows(
                    List.of(vectorRow(kbA, chunkA), vectorRow(kbB, kbB * 1000L)),
                    List.of(new float[] {1f, 2f, 3f}, new float[] {1f, 2f, 3f}));
            return null;
        }))
                .as("系统通道可见两库后，同批跨租户仍必须拒绝")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("同一批 embeddings 跨租户");
    }

    @Test
    @DisplayName("auto 档：vector_stores XML jsonb 在真 PG 往返（resultMap 读 + 参数 TypeHandler 写）")
    void vectorStoreXmlJsonbRoundTripOnPostgres() {
        int tenant = TENANT_SEQ.incrementAndGet();
        long storeId = 7700019000000000001L + tenant;
        var admin = adminJdbc();
        admin.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')", tenant, "it-vs");
        admin.update("INSERT INTO knowledge_bases (id, name, tenant_id) VALUES (?, ?, ?)",
                tenant * 1000L + 1, "it-vs-kb", tenant);

        TenantContext.set((long) tenant, null, null, false, null, false);
        try {
            VectorStore store = new VectorStore();
            store.setId(storeId);
            store.setTenantId((long) tenant);
            store.setName("it-vector-store");
            store.setEngineType("postgres");
            ConnectionConfig connection = new ConnectionConfig();
            connection.addr = "127.0.0.1:5432";
            connection.database = "ragagent";
            connection.version = "16.2";
            store.setConnectionConfig(connection);
            IndexConfig index = new IndexConfig();
            index.indexName = "it_embeddings";
            index.numberOfShards = 2;
            store.setIndexConfig(index);
            assertThat(vectorStoreRepository.create(store, java.time.OffsetDateTime.now()))
                    .isEqualTo(1);

            VectorStore read = vectorStoreRepository.getById(tenant, storeId);
            assertThat(read).isNotNull();
            assertThat(read.getConnectionConfig().addr).isEqualTo("127.0.0.1:5432");
            assertThat(read.getConnectionConfig().version).isEqualTo("16.2");
            assertThat(read.getIndexConfig().indexName).isEqualTo("it_embeddings");

            read.setConnectionConfig(new ConnectionConfig());
            read.getConnectionConfig().version = "16.3";
            assertThat(vectorStoreRepository.updateConnectionConfig(read)).isEqualTo(1);
            assertThat(vectorStoreRepository.getById(tenant, storeId)
                    .getConnectionConfig().version).isEqualTo("16.3");
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    @DisplayName("auto 档：chunks JOIN knowledges 的租户条件按表别名注入，不产生歧义列")
    void grepJoinIsQualifiedByTableAlias() {
        tenantA = TENANT_SEQ.incrementAndGet();
        long kb = kbIdOf(tenantA);
        TenantContext.set((long) tenantA, null, null, false, null, false);
        try {
            // 别名缺失时注入裸 tenant_id，两表同名列 ⇒ PG 报 ambiguous；有别名才能执行
            assertThat(grepChunkMapper.grepPostgres(List.of(), List.of(),
                    List.of(new GrepKbScope(kb, (long) tenantA)), List.of("it-no-match")))
                    .isEmpty();
        } finally {
            TenantContext.clear();
        }
    }

    private static IndexRow vectorRow(long kbId, long chunkId) {
        return new IndexRow("it-src-" + chunkId, String.valueOf(chunkId),
                String.valueOf(kbId + 200), String.valueOf(kbId), "it-content", true, "");
    }

}
