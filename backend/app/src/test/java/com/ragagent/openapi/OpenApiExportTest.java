package com.ragagent.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.ragagent.agentengine.fixtures.ContractJson;
import com.ragagent.fixtures.GoldenContract;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/**
 * OpenAPI 快照门：把 springdoc 生成的 /v3/api-docs 与入库快照做**语义比对**（键序不计）。
 *
 * <p><b>为什么</b>：1422 个金片钉的是"请求→响应字节"，OpenAPI 快照钉的是
 * "契约形状"（路径/方法/字段/schema）——后者在 PR diff 里肉眼可审，
 * 前者只有跑测试才能发现。两者互补。</p>
 *
 * <p><b>重录</b>：契约有意变更时跑
 * {@code mvn -pl backend/app test -Dtest=OpenApiExportTest -Dcontract.refresh=true}
 * 重写快照，随代码同提交。drift（快照与实际不一致）即红。</p>
 *
 * <p>{@code /v3/api-docs} 在 AuthFilter 白名单（AuthFilter.java:206）
 * 且不在 RbacInterceptor 的 path patterns（仅 /api/v1/**）内，无需鉴权。</p>
 */
@SpringBootTest(properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
class OpenApiExportTest {

    private static final Path SNAPSHOT = Path.of("backend/app/src/test/resources/contracts/openapi-snapshot.json");
    private static final Path TARGET = Path.of("backend/app/target/openapi.json");

    @Autowired
    private MockMvc mockMvc;

    @Test
    void openApiSnapshotMatchesCommitted() throws Exception {
        String actual = mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
        assertThat(actual).contains("\"openapi\"");

        // 始终写 target/ 供前端类型生成消费（frontend/packages/api-client 的输入）
        Files.createDirectories(TARGET.getParent());
        Files.writeString(TARGET, actual);

        if (GoldenContract.REFRESH || !Files.exists(SNAPSHOT)) {
            Files.createDirectories(SNAPSHOT.getParent());
            Files.writeString(SNAPSHOT, actual);
        }
        // 键序不是契约：springdoc 的属性/路径顺序随 JDK 与 Jackson 的反射顺序而变
        // （Temurin 与 Homebrew 的同一版本 JDK 就会排出不同顺序）。两侧同走 ContractJson.semantic
        // （键排序 + 紧凑分隔）后比较；路径/方法/字段/schema 的任何实质变化仍然必红。
        assertThat(ContractJson.semantic(actual))
                .as("OpenAPI 契约漂移：与 openapi-snapshot.json 不一致。有意变更请用 -Dcontract.refresh=true 重录并同提交")
                .isEqualTo(ContractJson.semantic(Files.readString(SNAPSHOT)));
    }

    /** 创建租户的请求/响应必须是具体 schema，且 201 与实现一致。 */
    @Test
    void tenantCreateIsTyped() throws Exception {
        var docs = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Files.readString(SNAPSHOT));
        var post = docs.path("paths").path("/api/admin/v1/tenants").path("post");
        assertThat(post.path("requestBody").path("required").asBoolean()).isTrue();
        assertThat(post.path("requestBody").path("content").path("application/json")
                .path("schema").path("$ref").asText())
                .isEqualTo("#/components/schemas/CreateTenantRequest");
        assertThat(post.path("responses").has("201")).isTrue();
        assertThat(post.path("responses").path("201").path("content").path("*/*")
                .path("schema").path("$ref").asText())
                .isEqualTo("#/components/schemas/TenantCreateRespVo");
        var request = docs.path("components").path("schemas").path("CreateTenantRequest");
        assertThat(request.path("properties").path("name").path("type").asText()).isEqualTo("string");
        assertThat(request.path("required").toString()).contains("\"name\"");
    }
}
