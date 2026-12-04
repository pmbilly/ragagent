package com.ragagent.agentmanagement.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.framework.jsonbind.JsonMappers;
import org.junit.jupiter.api.Test;

/** Agent config 的对象 ID 叶子在落库前统一为字符串；tag/seq 显示序列保持数字。 */
class AgentRequestAssemblerTest {

    @Test
    void normalizesObjectIdLeaves() throws Exception {
        ObjectNode cfg = (ObjectNode) JsonMappers.lenient().readTree("""
                {"modelId":2128298766956683266,"knowledgeBases":[2128298766956683266,
                  "2128298766956683267"],"mcpServices":[42],"tagIds":[965001],
                 "nested":{"knowledgeBaseId":2128298766956683266},"seqId":42}
                """);

        ObjectNode out = AgentRequestAssembler.normalizeConfig(cfg);

        assertThat(out.path("modelId").isTextual()).isTrue();
        assertThat(out.path("knowledgeBases").get(0).isTextual()).isTrue();
        assertThat(out.path("knowledgeBases").get(1).asText())
                .isEqualTo("2128298766956683267");
        assertThat(out.path("mcpServices").get(0).asText()).isEqualTo("42");
        assertThat(out.path("tagIds").get(0).isNumber()).isTrue();
        assertThat(out.path("nested").path("knowledgeBaseId").isTextual()).isTrue();
        assertThat(out.path("seqId").isNumber()).isTrue();
    }
}
