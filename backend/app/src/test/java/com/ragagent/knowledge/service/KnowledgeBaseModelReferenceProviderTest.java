package com.ragagent.knowledge.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeBaseAsrConfig;
import com.ragagent.knowledge.domain.KnowledgeBaseImageProcessingConfig;
import com.ragagent.knowledge.domain.KnowledgeBaseVlmConfig;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.model.api.ModelReferenceProvider;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 知识库引用绑定：租户过滤、name/id 排序、绑定标签与顺序。 */
class KnowledgeBaseModelReferenceProviderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("只返回本租户且绑定了该模型的 KB，按 name/id 升序")
    void filtersTenantSortsAndLabelsBindings() throws Exception {
        KnowledgeBaseRepository repo = mock(KnowledgeBaseRepository.class);
        KnowledgeBase full = kb(1L, "A", 7L, null);
        full.setEmbeddingModelId(100L);
        full.setSummaryModelId(101L);
        KnowledgeBaseImageProcessingConfig image = new KnowledgeBaseImageProcessingConfig();
        image.setModelId("102");
        full.setImageProcessingConfig(image);
        KnowledgeBaseVlmConfig vlm = new KnowledgeBaseVlmConfig();
        vlm.setModelId("103");
        full.setVlmConfig(vlm);
        KnowledgeBaseAsrConfig asr = new KnowledgeBaseAsrConfig();
        asr.setModelId("104");
        full.setAsrConfig(asr);
        full.setWikiConfig(MAPPER.readTree("{\"synthesisModelId\":\"105\"}"));
        when(repo.listAll()).thenReturn(List.of(
                kb(3L, "B", 7L, null),
                kb(2L, "B", 7L, null),
                full,
                kb(9L, "A", 99L, null)));

        KnowledgeBaseModelReferenceProvider provider = new KnowledgeBaseModelReferenceProvider(repo);

        assertThat(provider.references(7L, "100"))
                .extracting(ModelReferenceProvider.Reference::id)
                .containsExactly("1");

        List<ModelReferenceProvider.Reference> refs = provider.references(7L, "100");
        assertThat(refs.get(0).bindings()).contains("embedding_model");
        assertThat(provider.references(7L, "101").get(0).bindings()).contains("summary_model");
        assertThat(provider.references(7L, "102").get(0).bindings()).contains("image_processing_model");
        assertThat(provider.references(7L, "103").get(0).bindings()).contains("vlm_model");
        assertThat(provider.references(7L, "104").get(0).bindings()).contains("asr_model");
        assertThat(provider.references(7L, "105").get(0).bindings()).contains("wiki_synthesis_model");
        assertThat(provider.references(7L, "999")).isEmpty();
    }

    @Test
    @DisplayName("同名 KB 按 id 升序；跨租户同 id 不混入")
    void tieBreakerById() {
        KnowledgeBaseRepository repo = mock(KnowledgeBaseRepository.class);
        when(repo.listAll()).thenReturn(List.of(
                kb(30L, "same", 7L, 100L),
                kb(10L, "same", 7L, 100L),
                kb(5L, "same", 8L, 100L)));

        KnowledgeBaseModelReferenceProvider provider = new KnowledgeBaseModelReferenceProvider(repo);

        assertThat(provider.references(7L, "100"))
                .extracting(ModelReferenceProvider.Reference::id)
                .containsExactly("10", "30");
    }

    private static KnowledgeBase kb(long id, String name, long tenantId, Long embeddingModelId) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(id);
        kb.setName(name);
        kb.setTenantId(tenantId);
        kb.setEmbeddingModelId(embeddingModelId);
        return kb;
    }
}
