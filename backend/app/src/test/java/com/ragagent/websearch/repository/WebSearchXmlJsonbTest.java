package com.ragagent.websearch.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.TestSchema;
import com.ragagent.websearch.config.WebSearchProviderParams;
import com.ragagent.websearch.domain.WebSearchProviderEntity;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Task 3：web_search_providers.parameters 的 XML 双向 jsonb 映射。 */
@SpringBootTest
class WebSearchXmlJsonbTest {

    private static final long TENANT = 10102L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private WebSearchProviderRepository repository;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    @Test
    @DisplayName("create → list/getById：parameters jsonb 两向可往返")
    void jsonbRoundTrip() {
        WebSearchProviderEntity entity = new WebSearchProviderEntity();
        entity.setId(900002L);
        entity.setTenantId(TENANT);
        entity.setName("searxng");
        entity.setProvider("searxng");
        entity.setDescription("xml jsonb");
        entity.setDefault(true);
        WebSearchProviderParams params = new WebSearchProviderParams();
        params.setBaseUrl("https://search.example.test");
        params.setEngineId("engine-1");
        params.setExtraConfig(Map.of("k", "v"));
        entity.setParameters(params);

        assertThat(repository.create(entity, OffsetDateTime.now())).isEqualTo(1);

        WebSearchProviderEntity read = repository.getById(TENANT, 900002L);
        assertThat(read).isNotNull();
        assertThat(read.isDefault()).isTrue();
        assertThat(read.getParameters().getBaseUrl()).isEqualTo("https://search.example.test");
        assertThat(read.getParameters().getEngineId()).isEqualTo("engine-1");
        assertThat(read.getParameters().getExtraConfig()).containsEntry("k", "v");
        assertThat(repository.list(TENANT)).extracting(WebSearchProviderEntity::getId)
                .containsExactly(900002L);
    }
}
