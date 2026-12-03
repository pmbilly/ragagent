package com.ragagent.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** OpenAPI 对象 ID 契约：ID schema 必须是 string；seqId/tagId 显示序列保持 integer。 */
class OpenApiIdSchemaTest {

    @Test
    void objectIdSchemasAreStrings() throws Exception {
        JsonNode schemas = new ObjectMapper()
                .readTree(Files.readString(
                        Path.of("backend/app/src/test/resources/contracts/openapi-snapshot.json")))
                .path("components").path("schemas");
        List<String> numericIds = new ArrayList<>();
        schemas.fields().forEachRemaining(schema -> schema.getValue().path("properties")
                .fields().forEachRemaining(property -> {
                    String name = property.getKey();
                    JsonNode type = property.getValue().path("type");
                    if (isObjectId(name) && "integer".equals(type.asText())) {
                        numericIds.add(schema.getKey() + "." + name);
                    }
                }));
        assertThat(numericIds).as("OpenAPI 对象 ID 必须为 string").isEmpty();

        assertThat(schemas.path("AuditLogListRespVo").path("properties")
                .path("nextCursor").path("type").asText()).isEqualTo("string");
        assertThat(schemas.path("ChunkRespVo").path("properties")
                .path("seqId").path("type").asText()).isEqualTo("integer");
    }

    private static boolean isObjectId(String name) {
        return (name.equals("id") || name.equals("nextCursor") || name.endsWith("Id")
                || name.endsWith("_id")) && !name.equals("seqId") && !name.equals("tagId");
    }
}
