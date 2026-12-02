package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.config.MybatisPlusConfig;
import com.ragagent.config.TenantDataSourceWiring;
import com.ragagent.favorite.domain.UserResourceFavorite;
import com.ragagent.favorite.mapper.UserResourceFavoriteMapper;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.wiki.domain.TaskDeadLetter;
import com.ragagent.knowledge.wiki.domain.TaskPendingOp;
import com.ragagent.knowledge.wiki.mapper.TaskDeadLetterMapper;
import com.ragagent.knowledge.wiki.mapper.TaskPendingOpMapper;
import com.ragagent.memory.domain.extraction.MemoryExtractionState;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.item.MemoryItemEmbedding;
import com.ragagent.memory.domain.scope.MemorySubject;
import com.ragagent.memory.mapper.MemoryItemEmbeddingMapper;
import com.ragagent.memory.mapper.MemoryItemMapper;
import com.ragagent.memory.mapper.MemorySubjectMapper;
import com.ragagent.model.domain.Model;
import com.ragagent.model.mapper.ModelMapper;
import com.ragagent.modelruntime.api.ModelParameters;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.vectorstore.domain.VectorStore;
import com.ragagent.vectorstore.mapper.VectorStoreMapper;
import com.ragagent.websearch.config.WebSearchProviderParams;
import com.ragagent.websearch.domain.WebSearchProviderEntity;
import com.ragagent.websearch.mapper.WebSearchProviderMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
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

/**
 * 记忆/模型/向量库/网页搜索/收藏/任务表 bigint 主键的真实 PostgreSQL 读写验证（新 V1）。
 *
 * <p>H2 会隐式把数字字符串塞进 bigint，掩盖"绑定 String 到 bigint"的错误；本 IT 走
 * {@code ragagent_app} 应用角色 + 真实 V1，连续写记忆主体/条目/向量、模型（含 code）、
 * 向量库、网页搜索、收藏、任务待办/死信，断言 ASSIGN_ID 回填、Long 引用可写、外部 JSON
 * 仍输出十进制字符串、{@code subjectId} 保持字符串。</p>
 *
 * <p>跳过语义：{@code RAGAGENT_PG_IT=true} 才执行（同既有 PG IT）。</p>
 */
@SpringBootTest(classes = MemoryModelVectorIdIT.ItConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class MemoryModelVectorIdIT {

    @Configuration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class})
    @Import({TenantDataSourceWiring.class, MybatisPlusConfig.class})
    @MapperScan({"com.ragagent.memory.mapper", "com.ragagent.model.mapper",
            "com.ragagent.vectorstore.mapper", "com.ragagent.websearch.mapper",
            "com.ragagent.favorite.mapper", "com.ragagent.knowledge.wiki.mapper"})
    static class ItConfig {
    }

    private static final AtomicLong TENANT_SEQ = new AtomicLong(9800);

    @Autowired
    private DataSource dataSource;
    @Autowired
    private MemorySubjectMapper subjectMapper;
    @Autowired
    private MemoryItemMapper itemMapper;
    @Autowired
    private MemoryItemEmbeddingMapper embeddingMapper;
    @Autowired
    private ModelMapper modelMapper;
    @Autowired
    private VectorStoreMapper vectorStoreMapper;
    @Autowired
    private WebSearchProviderMapper providerMapper;
    @Autowired
    private UserResourceFavoriteMapper favoriteMapper;
    @Autowired
    private TaskPendingOpMapper pendingOpMapper;
    @Autowired
    private TaskDeadLetterMapper deadLetterMapper;

    private JdbcTemplate adminJdbc;
    private long tenantId;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        var pg = PostgresTenantIsolationInfra.start();
        registry.add("spring.datasource.url", () -> PostgresTenantIsolationInfra.appJdbcUrl(pg));
        registry.add("spring.datasource.username", () -> PostgresTenantIsolationInfra.APP_USER);
        registry.add("spring.datasource.password", () -> PostgresTenantIsolationInfra.APP_PASSWORD);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("ragagent.persistence.tenant-line", () -> "off");
    }

    @BeforeAll
    static void startInfra() {
        PostgresTenantIsolationInfra.start();
    }

    @BeforeEach
    void seedTenant() {
        var pg = PostgresTenantIsolationInfra.start();
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(
                pg.getJdbcUrl(), PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD));
        tenantId = TENANT_SEQ.incrementAndGet();
        adminJdbc.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')",
                tenantId, "memory-model-vector-" + tenantId);
        TenantContext.set(tenantId, null, null, false, null, false);
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("bigint 主键：记忆/模型/向量库/网页搜索/收藏/任务写入与读回，外部 JSON ID 为字符串")
    void writesMemoryModelVectorRowsWithBigintIds() throws Exception {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        Model model = new Model();
        model.setCode("it-embedding-" + tenantId);
        model.setTenantId(tenantId);
        model.setName("it-embedding");
        model.setDisplayName("it-embedding");
        model.setType("Embedding");
        model.setSource("remote");
        model.setDescription("");
        model.setParameters(new ModelParameters());
        model.setIsDefault(false);
        model.setIsBuiltin(false);
        model.setManagedBy("");
        model.setStatus("active");
        model.setCreatedAt(now);
        model.setUpdatedAt(now);
        modelMapper.insert(model);
        assertThat(model.getId()).isNotNull().isPositive();
        Model modelRead = modelMapper.selectById(model.getId());
        assertThat(modelRead).isNotNull();
        assertThat(modelRead.getCode()).isEqualTo("it-embedding-" + tenantId);

        MemorySubject subject = new MemorySubject();
        subject.setId(IdWorker.getId());
        subject.setTenantId(tenantId);
        subject.setSubjectId("web_user:it-1");
        subject.setEnabled(true);
        subject.setPendingSessions(new java.util.ArrayList<>());
        subject.setExtractionState(new MemoryExtractionState());
        subject.setCreatedAt(now);
        subject.setUpdatedAt(now);
        assertThat(subjectMapper.insertIfAbsentPostgres(subject)).isEqualTo(1);
        assertThat(subject.getId()).isPositive();

        MemoryItem item = new MemoryItem();
        item.setTenantId(tenantId);
        item.setSubjectId(subject.getSubjectId());
        item.setKind("fact");
        item.setContent("production is PostgreSQL");
        item.setTopic("database");
        item.setNormalizedKey("db");
        item.setImportance(3);
        item.setOrigin("manual");
        item.setStatus("active");
        item.setSourceSessionId(910001L);
        item.setSourceMessageId(910002L);
        item.setValidFrom(now);
        item.setReplacesId(910003L);
        item.setSupersededBy(910004L);
        item.setCreatedAt(now);
        item.setUpdatedAt(now);
        itemMapper.insert(item);
        assertThat(item.getId()).isNotNull().isPositive();

        MemoryItem itemRead = itemMapper.selectScoped(tenantId, subject.getSubjectId(), item.getId());
        assertThat(itemRead).isNotNull();
        assertThat(itemRead.getSourceSessionId()).isEqualTo(910001L);
        assertThat(itemRead.getSourceMessageId()).isEqualTo(910002L);
        assertThat(itemRead.getReplacesId()).isEqualTo(910003L);
        assertThat(itemRead.getSupersededBy()).isEqualTo(910004L);
        assertThat(itemRead.getSubjectId()).isEqualTo("web_user:it-1");

        String itemJson = JsonMappers.lenient().writeValueAsString(itemRead);
        assertThat(itemJson).contains("\"id\":\"" + item.getId() + "\"");
        assertThat(itemJson).contains("\"sourceSessionId\":\"910001\"");
        assertThat(itemJson).contains("\"subjectId\":\"web_user:it-1\"");
        assertThat(itemJson).doesNotContain("\"id\":" + item.getId());

        MemoryItemEmbedding embedding = new MemoryItemEmbedding();
        embedding.setItemId(item.getId());
        embedding.setTenantId(tenantId);
        embedding.setSubjectId(subject.getSubjectId());
        embedding.setModelId(model.getId());
        embedding.setDims(3);
        embedding.setVector(new byte[]{1, 2, 3});
        embedding.setCreatedAt(now);
        embedding.setUpdatedAt(now);
        assertThat(embeddingMapper.upsertPostgres(embedding)).isEqualTo(1);
        MemoryItemEmbedding embeddingRead = embeddingMapper.selectByItemId(item.getId());
        assertThat(embeddingRead).isNotNull();
        assertThat(embeddingRead.getModelId()).isEqualTo(model.getId());

        VectorStore store = new VectorStore();
        store.setId(IdWorker.getId());
        store.setTenantId(tenantId);
        store.setName("it-vector-store");
        store.setEngineType("postgres");
        store.setConnectionConfig(new ConnectionConfig());
        store.setIndexConfig(new IndexConfig());
        assertThat(vectorStoreMapper.create(store, now)).isEqualTo(1);
        VectorStore storeRead = vectorStoreMapper.getById(tenantId, store.getId());
        assertThat(storeRead).isNotNull();
        assertThat(storeRead.getId()).isEqualTo(store.getId());

        WebSearchProviderEntity provider = new WebSearchProviderEntity();
        provider.setId(IdWorker.getId());
        provider.setTenantId(tenantId);
        provider.setName("it-provider");
        provider.setProvider("duckduckgo");
        provider.setDescription("");
        provider.setParameters(new WebSearchProviderParams());
        provider.setDefault(false);
        assertThat(providerMapper.create(provider, now)).isEqualTo(1);
        assertThat(providerMapper.getById(tenantId, provider.getId()).getName())
                .isEqualTo("it-provider");

        UserResourceFavorite favorite = new UserResourceFavorite();
        favorite.setUserId("it-user");
        favorite.setTenantId(tenantId);
        favorite.setResourceType(UserResourceFavorite.RESOURCE_TYPE_KB);
        favorite.setResourceId(910005L);
        favorite.setCreatedAt(now);
        assertThat(favoriteMapper.insert(favorite)).isEqualTo(1);
        UserResourceFavorite favoriteRead = favoriteMapper.find("it-user", tenantId,
                UserResourceFavorite.RESOURCE_TYPE_KB, 910005L);
        assertThat(favoriteRead).isNotNull();
        assertThat(favoriteRead.getResourceId()).isEqualTo(910005L);

        TaskPendingOp pending = new TaskPendingOp();
        pending.setTenantId(tenantId);
        pending.setTaskType("wiki:ingest");
        pending.setScope("knowledge_base");
        pending.setScopeId("9001");
        pending.setOp("ingest");
        pending.setDedupKey("910006");
        pending.setPayload(JsonMappers.lenient().readTree("{\"knowledge_id\":\"910006\"}"));
        pendingOpMapper.insert(pending);
        assertThat(pending.getId()).isNotNull().isPositive();
        TaskPendingOp pendingRead = pendingOpMapper.selectById(pending.getId());
        assertThat(pendingRead).isNotNull();
        assertThat(pendingRead.getScopeId()).isEqualTo("9001");
        assertThat(pendingRead.getId()).isEqualTo(pending.getId());

        TaskDeadLetter deadLetter = new TaskDeadLetter();
        deadLetter.setTenantId(tenantId);
        deadLetter.setTaskType("wiki:ingest");
        deadLetter.setScope("knowledge_base");
        deadLetter.setScopeId("9001");
        deadLetter.setRelatedId("910006");
        deadLetter.setPayload(JsonMappers.lenient().readTree("{\"knowledge_id\":\"910006\"}"));
        deadLetter.setLastError("it");
        deadLetter.setFailCount(3);
        deadLetter.setFailedAt(now);
        deadLetterMapper.insert(deadLetter);
        assertThat(deadLetter.getId()).isNotNull().isPositive();
        TaskDeadLetter deadRead = deadLetterMapper.selectById(deadLetter.getId());
        assertThat(deadRead).isNotNull();
        assertThat(deadRead.getRelatedId()).isEqualTo("910006");
        assertThat(deadRead.getId()).isEqualTo(deadLetter.getId());
    }
}
