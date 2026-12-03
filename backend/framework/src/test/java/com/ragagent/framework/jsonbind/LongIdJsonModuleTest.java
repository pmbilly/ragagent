package com.ragagent.framework.jsonbind;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

/** 契约 JSON 的对象 ID 规则：Long 主键/引用 → 字符串；seqId/计数保持 number。 */
class LongIdJsonModuleTest {

    static final class Fixture {
        public Long id = 2128298766956683266L;
        public long tenantId = 2128298766956683266L;
        public Long seqId = 960001L;
        public Long tagId = 965001L;
        public long nextCursor = 42L;
        public long count = 42L;
        public Long optionalId = null;
        public String code = "builtin-chat";
    }

    @Test
    void objectIdsSerializeAsDecimalStrings() {
        JsonNode json = JsonMappers.lenient().valueToTree(new Fixture());

        assertThat(json.get("id").isTextual()).isTrue();
        assertThat(json.get("id").asText()).isEqualTo("2128298766956683266");
        assertThat(json.get("tenantId").isTextual()).isTrue();
        assertThat(json.get("tenantId").asText()).isEqualTo("2128298766956683266");
        assertThat(json.get("seqId").isNumber()).isTrue();
        assertThat(json.get("tagId").isNumber()).isTrue();
        assertThat(json.get("nextCursor").isTextual()).isTrue();
        assertThat(json.get("nextCursor").asText()).isEqualTo("42");
        assertThat(json.get("count").isNumber()).isTrue();
        assertThat(json.get("optionalId").isNull()).isTrue();
        assertThat(json.get("code").asText()).isEqualTo("builtin-chat");
    }
}
