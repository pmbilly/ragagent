package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.config.MybatisPlusConfig;
import com.ragagent.config.TenantDataSourceWiring;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.chunk.ChunkRowViews;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.mapper.ChunkMapper;
import com.ragagent.knowledge.mapper.KnowledgeBaseMapper;
import com.ragagent.knowledge.mapper.KnowledgeMapper;
import com.ragagent.knowledge.mapper.KnowledgeTagMapper;
import com.ragagent.knowledge.service.base.KnowledgeBaseRowViews;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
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
 * 知识域 bigint 主键的真实 PostgreSQL 读写验证（新 V1）。
 *
 * <p>H2 的隐式类型转换会掩盖 varchar/bigint 绑定错误；本 IT 走应用角色 + 真实
 * {@code bigint} 列连续写入 KB → 文档 → 分块 → 标签 → 关系，断言
 * {@code ASSIGN_ID} 回填、引用列可写、读回类型为数字，且 HTTP 边界的 ID 仍格式化为字符串。</p>
 *
 * <p>跳过语义：{@code RAGAGENT_PG_IT=true} 才执行（同既有 PG IT）。</p>
 */
@SpringBootTest(classes = KnowledgeIdIT.ItConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class KnowledgeIdIT {

    @Configuration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class})
    @Import({TenantDataSourceWiring.class, MybatisPlusConfig.class})
    @MapperScan({"com.ragagent.knowledge.mapper", "com.ragagent.knowledge.wiki.mapper"})
    static class ItConfig {
    }

    private static final AtomicLong TENANT_SEQ = new AtomicLong(9400);

    @Autowired
    private DataSource dataSource;
    @Autowired
    private KnowledgeBaseMapper kbMapper;
    @Autowired
    private KnowledgeMapper knowledgeMapper;
    @Autowired
    private ChunkMapper chunkMapper;
    @Autowired
    private KnowledgeTagMapper tagMapper;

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
                tenantId, "knowledge-id-" + tenantId);
        TenantContext.set(tenantId, null, null, false, null, false);
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("bigint 主键：KB/文档/分块/标签/关系写入与读回，响应 ID 仍为字符串")
    void writesKnowledgeRowsWithBigintIds() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        KnowledgeBase kb = new KnowledgeBase();
        kb.setName("it-kb");
        kb.setType("document");
        kb.setTenantId(tenantId);
        kb.setEmbeddingModelId(1L);
        kb.setSummaryModelId(1L);
        kb.setCreatedAt(now);
        kb.setUpdatedAt(now);
        kbMapper.insert(kb);
        assertThat(kb.getId()).isNotNull().isPositive();

        Knowledge knowledge = new Knowledge();
        knowledge.setTenantId(tenantId);
        knowledge.setKnowledgeBaseId(kb.getId());
        knowledge.setType("file");
        knowledge.setTitle("it-doc");
        knowledge.setSource("it://doc");
        knowledge.setEmbeddingModelId(1L);
        knowledge.setCreatedAt(now);
        knowledge.setUpdatedAt(now);
        knowledgeMapper.insert(knowledge);
        assertThat(knowledge.getId()).isNotNull().isPositive();

        Chunk chunk = new Chunk();
        chunk.setTenantId(tenantId);
        chunk.setKnowledgeId(knowledge.getId());
        chunk.setKnowledgeBaseId(kb.getId());
        chunk.setContent("hello bigint");
        chunk.setChunkIndex(0);
        chunk.setChunkType("text");
        chunk.setStartAt(0);
        chunk.setEndAt(12);
        chunk.setCreatedAt(now);
        chunk.setUpdatedAt(now);
        chunkMapper.insert(chunk);
        assertThat(chunk.getId()).isNotNull().isPositive();

        KnowledgeTag tag = new KnowledgeTag();
        tag.setTenantId(tenantId);
        tag.setKnowledgeBaseId(kb.getId());
        tag.setName("it-tag");
        tag.setId(IdWorker.getId());
        tag.setColor("");
        tag.setSortOrder(0);
        tag.setCreatedAt(now);
        tag.setUpdatedAt(now);
        tagMapper.insertTagPg(tag);
        assertThat(tag.getId()).isNotNull().isPositive();
        tag.setSeqId(tagMapper.selectSeqIdById(tag.getId()));

        tagMapper.insertRelation(knowledge.getId(), tag.getId(), tenantId);

        Knowledge readBack = knowledgeMapper.selectById(knowledge.getId());
        assertThat(readBack).isNotNull();
        assertThat(readBack.getKnowledgeBaseId()).isEqualTo(kb.getId());

        Chunk chunkRead = chunkMapper.selectById(chunk.getId());
        assertThat(chunkRead).isNotNull();
        assertThat(chunkRead.getKnowledgeId()).isEqualTo(knowledge.getId());
        assertThat(chunkRead.getKnowledgeBaseId()).isEqualTo(kb.getId());

        List<Long> related = tagMapper.selectKnowledgeIdsByTagIds(tenantId, kb.getId(),
                List.of(tag.getId()));
        assertThat(related).containsExactly(knowledge.getId());

        // HTTP 边界：实体 Long → 契约视图字符串（既有语义不受 bigint 迁移影响）
        KnowledgeBaseRowView kbView = KnowledgeBaseRowViews.rowView(kb);
        assertThat(kbView.getId()).isEqualTo(IdCodec.format(kb.getId()));
        assertThat(ChunkRowViews.rowView(chunk).getId()).isEqualTo(IdCodec.format(chunk.getId()));
        assertThat(ChunkRowViews.rowView(chunk).getKnowledgeId())
                .isEqualTo(IdCodec.format(knowledge.getId()));
    }
}
