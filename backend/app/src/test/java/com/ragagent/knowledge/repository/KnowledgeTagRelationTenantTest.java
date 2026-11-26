package com.ragagent.knowledge.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 标签关系的租户归属（H2）：关系行没有实体，tenant_id 必须由调用方
 * 从 knowledge/tag 父行复制，不能留空。
 */
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeTagRelationTenantTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private KnowledgeTagRepository repository;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    @Test
    void relationCarriesTenantFromParentKnowledge() {
        repository.insertRelation("k-tenant", "tag-tenant", 10002L);

        assertThat(jdbc.queryForObject(
                "SELECT tenant_id FROM knowledge_tag_relations"
                        + " WHERE knowledge_id = 'k-tenant' AND tag_id = 'tag-tenant'",
                Long.class)).isEqualTo(10002L);
    }
}
