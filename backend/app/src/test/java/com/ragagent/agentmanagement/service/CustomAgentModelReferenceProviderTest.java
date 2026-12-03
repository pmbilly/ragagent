package com.ragagent.agentmanagement.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.agentmanagement.domain.CustomAgentEntity;
import com.ragagent.agentmanagement.repository.CustomAgentRepository;
import com.ragagent.model.api.ModelReferenceProvider;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 智能体引用绑定：config 解析、绑定标签与顺序、name/id 排序。 */
class CustomAgentModelReferenceProviderTest {

    @Test
    @DisplayName("解析 agent config 的模型绑定，按 name/id 升序")
    void parsesBindingsAndSorts() {
        CustomAgentRepository repo = mock(CustomAgentRepository.class);
        when(repo.listByTenant(7L)).thenReturn(List.of(
                agent(3L, "B", "{\"modelId\":\"100\"}"),
                agent(1L, "A", "{\"modelId\":\"100\",\"rerankModelId\":\"100\","
                        + "\"vlmModelId\":\"100\",\"asrModelId\":\"100\","
                        + "\"queryUnderstandModelId\":\"100\","
                        + "\"questionSuggestions\":{\"followUps\":{\"modelId\":\"100\"}}}"),
                agent(2L, "A", "{\"modelId\":\"999\"}")));

        CustomAgentModelReferenceProvider provider = new CustomAgentModelReferenceProvider(repo);

        List<ModelReferenceProvider.Reference> refs = provider.references(7L, "100");
        assertThat(refs).extracting(ModelReferenceProvider.Reference::id)
                .containsExactly("1", "3");
        assertThat(refs.get(0).bindings()).containsExactly(
                "chat_model", "rerank_model", "vlm_model", "asr_model",
                "query_understand_model", "follow_up_model");
    }

    @Test
    @DisplayName("坏 config/空 config 不进引用列表")
    void ignoresBrokenConfig() {
        CustomAgentRepository repo = mock(CustomAgentRepository.class);
        when(repo.listByTenant(7L)).thenReturn(List.of(
                agent(1L, "broken", "{not-json"),
                agent(2L, "blank", ""),
                agent(3L, "hit", "{\"modelId\":\"100\"}")));

        CustomAgentModelReferenceProvider provider = new CustomAgentModelReferenceProvider(repo);

        assertThat(provider.references(7L, "100"))
                .extracting(ModelReferenceProvider.Reference::id)
                .containsExactly("3");
    }

    private static CustomAgentEntity agent(long id, String name, String config) {
        CustomAgentEntity entity = new CustomAgentEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setConfig(config);
        return entity;
    }
}
