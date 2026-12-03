package com.ragagent.model.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.model.api.ModelReferenceProvider;
import com.ragagent.model.repository.ModelRepository;
import com.ragagent.modelruntime.api.ModelConfigValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ModelUsage 收口后的聚合语义：详情字段序、总数/截断、provider 顺序与记忆绑定不变。
 */
class ModelServiceModelUsageTest {

    private static final String MODEL_ID = "100";

    @Test
    @DisplayName("provider 聚合保持字段序、50 条截断与总数统计")
    void aggregatesProvidersAndTruncatesAtFifty() {
        List<ModelReferenceProvider.Reference> kbs = new ArrayList<>();
        for (int i = 1; i <= 51; i++) {
            kbs.add(new ModelReferenceProvider.Reference("kb-" + i, "KB " + i,
                    List.of("embedding_model")));
        }
        ModelReferenceProvider knowledge = provider(ModelReferenceProvider.Kind.KNOWLEDGE_BASE, kbs);
        ModelReferenceProvider agent = provider(ModelReferenceProvider.Kind.AGENT,
                List.of(new ModelReferenceProvider.Reference("agent-1", "Agent 1",
                        List.of("chat_model", "follow_up_model"))));
        TenantConfigLookup memory = mock(TenantConfigLookup.class);
        when(memory.memoryConfig(1L)).thenReturn(Map.of("embeddingModelId", MODEL_ID));

        ModelService service = new ModelService(mock(ModelRepository.class),
                List.of(knowledge, agent), memory, mock(ModelConfigValidator.class));

        JsonNode details = service.getModelUsageDetails(1L, MODEL_ID);

        assertThat(details.path("knowledgeBases")).hasSize(50);
        assertThat(details.path("knowledgeBaseTotal").asLong()).isEqualTo(51);
        assertThat(details.path("agentTotal").asLong()).isEqualTo(1);
        assertThat(details.path("knowledgeBases").get(0).path("id").asText()).isEqualTo("kb-1");
        assertThat(details.path("knowledgeBases").get(49).path("id").asText()).isEqualTo("kb-50");
        assertThat(details.path("agents").get(0).path("bindings"))
                .extracting(JsonNode::asText)
                .containsExactly("chat_model", "follow_up_model");
        assertThat(details.path("longTermMemory").path("bindings"))
                .extracting(JsonNode::asText)
                .containsExactly("embedding_model");
    }

    @Test
    @DisplayName("无 provider 命中：两个列表为空、总数为 0，字段仍在")
    void emptyProvidersKeepShape() {
        ModelService service = new ModelService(mock(ModelRepository.class),
                List.of(provider(ModelReferenceProvider.Kind.KNOWLEDGE_BASE, List.of())),
                mock(TenantConfigLookup.class), mock(ModelConfigValidator.class));

        JsonNode details = service.getModelUsageDetails(1L, MODEL_ID);

        assertThat(details.has("knowledgeBases")).isTrue();
        assertThat(details.has("agents")).isTrue();
        assertThat(details.path("knowledgeBaseTotal").asLong()).isZero();
        assertThat(details.path("agentTotal").asLong()).isZero();
        assertThat(details.path("longTermMemory").path("bindings")).isEmpty();
    }

    private static ModelReferenceProvider provider(ModelReferenceProvider.Kind kind,
            List<ModelReferenceProvider.Reference> refs) {
        return new ModelReferenceProvider() {
            @Override
            public Kind kind() {
                return kind;
            }

            @Override
            public List<Reference> references(long tenantId, String modelId) {
                return refs;
            }
        };
    }
}
