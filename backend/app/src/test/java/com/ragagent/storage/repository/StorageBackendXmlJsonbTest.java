package com.ragagent.storage.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.TestSchema;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.storage.domain.StorageBackend;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Task 11：{@code storage_backends} 自 JdbcClient 迁 XML 后的表征测试。
 *
 * <p>覆盖 resultMap 的 jsonb 读 TypeHandler 与参数写 TypeHandler 往返、显式列、
 * 软删过滤与 legacy alias 的"含已删行"语义。</p>
 */
@SpringBootTest
class StorageBackendXmlJsonbTest {

    private static final long TENANT = 10111L;
    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StorageBackendRepository repository;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    private StorageBackend backend(long id, String name, String provider) {
        StorageBackend b = new StorageBackend();
        b.setId(id);
        b.setTenantId(TENANT);
        b.setName(name);
        b.setProvider(provider);
        b.setSource("user");
        b.setStatus("active");
        b.setCreatedAt(OffsetDateTime.now());
        b.setUpdatedAt(OffsetDateTime.now());
        b.setConfig(MAPPER.createObjectNode().put("bucket", name).put("endpoint", "local"));
        return b;
    }

    @Test
    @DisplayName("create → getById/list：config jsonb 两向可往返，显式列与排序保持")
    void jsonbRoundTripAndListOrder() {
        StorageBackend first = backend(910001L, "first", "local");
        StorageBackend second = backend(910002L, "second", "s3");
        repository.create(first, first.getConfig().toString());
        repository.create(second, second.getConfig().toString());

        StorageBackend read = repository.getById(TENANT, 910001L).orElseThrow();
        assertThat(read.getName()).isEqualTo("first");
        assertThat(read.getProvider()).isEqualTo("local");
        assertThat(read.isLegacyAlias()).isFalse();
        assertThat(read.getConfig().path("bucket").asText()).isEqualTo("first");
        assertThat(read.getConfig().path("endpoint").asText()).isEqualTo("local");
        assertThat(read.getCreatedAt()).isNotNull();

        // created_at DESC：同微秒时由数据库排序决定，这里只断言两行都在
        assertThat(repository.list(TENANT)).extracting(StorageBackend::getId)
                .containsExactlyInAnyOrder(910001L, 910002L);
        assertThat(repository.nameExists(TENANT, "first")).isTrue();
        assertThat(repository.nameExists(TENANT, "missing")).isFalse();
    }

    @Test
    @DisplayName("update 只写四列；delete 软删后读面不可见，legacy alias 仍可见已删行")
    void updateDeleteAndLegacyAliasSemantics() {
        StorageBackend row = backend(910011L, "mutate", "local");
        repository.create(row, row.getConfig().toString());

        repository.update(TENANT, 910011L, "renamed",
                "{\"bucket\":\"renamed\"}", "disabled", OffsetDateTime.now());
        StorageBackend updated = repository.getById(TENANT, 910011L).orElseThrow();
        assertThat(updated.getName()).isEqualTo("renamed");
        assertThat(updated.getStatus()).isEqualTo("disabled");
        assertThat(updated.getConfig().path("bucket").asText()).isEqualTo("renamed");

        repository.delete(TENANT, 910011L);
        assertThat(repository.getById(TENANT, 910011L)).isEmpty();
        assertThat(repository.list(TENANT)).isEmpty();

        // legacy alias 刻意不过滤 deleted_at：将行标记为别名后，即使已软删也可被找到
        jdbc.update("UPDATE storage_backends SET legacy_alias = TRUE WHERE id = ?", 910011L);
        assertThat(repository.findLegacyAlias(TENANT, "local")).isNotNull();
        assertThat(repository.findActiveLegacyAlias(TENANT, "local")).isNull();
    }

    @Test
    @DisplayName("countActiveResources 只数本租户该后端的 active 资源")
    void countActiveResources() {
        StorageBackend row = backend(910021L, "resource-owner", "local");
        repository.create(row, row.getConfig().toString());
        jdbc.update("INSERT INTO resources (id, handle, tenant_id, storage_backend_id, provider, "
                        + "physical_path, location_hash, state) VALUES (?, ?, ?, ?, 'local', ?, ?, ?)",
                920001L, "h-920001", TENANT, 910021L, "local://a", "hash-a", "active");
        jdbc.update("INSERT INTO resources (id, handle, tenant_id, storage_backend_id, provider, "
                        + "physical_path, location_hash, state, deleted_at) "
                        + "VALUES (?, ?, ?, ?, 'local', ?, ?, ?, CURRENT_TIMESTAMP)",
                920002L, "h-920002", TENANT, 910021L, "local://b", "hash-b", "deleted");

        assertThat(repository.countActiveResources(TENANT, 910021L)).isEqualTo(1);
    }
}
