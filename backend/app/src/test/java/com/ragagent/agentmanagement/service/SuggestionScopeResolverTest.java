package com.ragagent.agentmanagement.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.agentmanagement.api.TagScope;
import com.ragagent.agentmanagement.repository.AgentQuestionRepository;
import com.ragagent.knowledge.api.kb.KnowledgeBaseCatalogPort;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 范围解析的既有行为：all/none/default、tag 合并、跨租户分组与 quick-answer 能力过滤。 */
class SuggestionScopeResolverTest {

    private final AgentQuestionRepository repo = mock(AgentQuestionRepository.class);
    private final KnowledgeBaseCatalogPort catalog = mock(KnowledgeBaseCatalogPort.class);
    private final SuggestionScopeResolver resolver = new SuggestionScopeResolver(repo, catalog);

    private static ObjectNode cfg(String json) throws Exception {
        return (ObjectNode) new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
    }

    @Test
    @DisplayName("kbSelectionMode=all：quick-answer 只保留具备 vector/keyword 能力的库")
    void allModeFiltersIncapableForQuickAnswer() throws Exception {
        when(catalog.listActiveCapabilities(null)).thenReturn(List.of(
                new KnowledgeBaseCatalogPort.KbCapability("kb-vector", true, false),
                new KnowledgeBaseCatalogPort.KbCapability("kb-keyword", false, true),
                new KnowledgeBaseCatalogPort.KbCapability("kb-none", false, false)));
        when(repo.findKbs(anyList())).thenReturn(List.of(
                row("kb-vector", 10L), row("kb-keyword", 10L)));

        var scope = resolver.resolve(cfg("""
                {"agentMode":"quick-answer","kbSelectionMode":"all"}
                """), List.of(), List.of(), List.of());

        assertThat(scope).isNotNull();
        assertThat(scope.effectiveKbIds()).containsExactly("kb-vector", "kb-keyword");
        assertThat(scope.kbGroups()).containsEntry(10L, List.of("kb-vector", "kb-keyword"));
    }

    @Test
    @DisplayName("kbSelectionMode=all：非 quick-answer 不过滤能力")
    void allModeKeepsIncapableForNormalAgent() throws Exception {
        when(catalog.listActiveCapabilities(null)).thenReturn(List.of(
                new KnowledgeBaseCatalogPort.KbCapability("kb-none", false, false)));
        when(repo.findKbs(anyList())).thenReturn(List.of(row("kb-none", 10L)));

        var scope = resolver.resolve(cfg("""
                {"agentMode":"agent","kbSelectionMode":"all"}
                """), List.of(), List.of(), List.of());

        assertThat(scope).isNotNull();
        assertThat(scope.effectiveKbIds()).containsExactly("kb-none");
    }

    @Test
    @DisplayName("kbSelectionMode=none：无知识范围")
    void noneModeReturnsNull() throws Exception {
        assertThat(resolver.resolve(cfg("""
                {"kbSelectionMode":"none"}
                """), List.of(), List.of(), List.of())).isNull();
    }

    @Test
    @DisplayName("缺省模式：读 config.knowledgeBases")
    void defaultModeReadsConfiguredKnowledgeBases() throws Exception {
        when(repo.findKbs(anyList())).thenReturn(List.of(row("kb-1", 10L)));

        var scope = resolver.resolve(cfg("""
                {"knowledgeBases":["kb-1"]}
                """), List.of(), List.of(), List.of());

        assertThat(scope).isNotNull();
        assertThat(scope.effectiveKbIds()).containsExactly("kb-1");
        assertThat(scope.kbGroups()).containsEntry(10L, List.of("kb-1"));
    }

    @Test
    @DisplayName("tag 合并：有效 tag 展开 knowledge，跨租户分组")
    void tagScopesMergeKnowledgeAndGroupByTenant() throws Exception {
        when(repo.findKbs(anyList())).thenReturn(List.of(row("kb-1", 10L)));
        when(repo.findTags(10L, List.of("tag-1"))).thenReturn(List.of(
                Map.of("id", "tag-1", "knowledgeBaseId", "kb-1")));
        when(repo.listKnowledgeIdsByTagIds(10L, "kb-1", List.of("tag-1")))
                .thenReturn(List.of("kn-1"));

        var scope = resolver.resolve(cfg("{}"), List.of(), List.of(),
                List.of(new TagScope("kb-1", List.of("tag-1"))));

        assertThat(scope).isNotNull();
        assertThat(scope.knowledgeIds()).containsExactly("kn-1");
        assertThat(scope.tagIdsByTenant()).containsEntry(10L, List.of("tag-1"));
        assertThat(scope.kbGroups()).containsEntry(10L, List.of("kb-1"));
    }

    @Test
    @DisplayName("tag 无可展开知识且无有效 tag：视为空范围")
    void invalidTagWithoutKnowledgeYieldsNull() throws Exception {
        when(repo.findKbs(anyList())).thenReturn(List.of(row("kb-1", 10L)));
        when(repo.findTags(anyLong(), anyList())).thenReturn(List.of());

        var scope = resolver.resolve(cfg("{}"), List.of(), List.of(),
                List.of(new TagScope("kb-1", List.of("tag-x"))));

        assertThat(scope).isNull();
    }

    @Test
    @DisplayName("跨租户 KB 分组：同库不同租户分别成组")
    void groupsKnowledgeBasesByTenant() throws Exception {
        when(repo.findKbs(anyList())).thenReturn(List.of(row("kb-1", 10L), row("kb-2", 20L)));

        var scope = resolver.resolve(cfg("{}"), List.of("kb-1", "kb-2"), List.of(), List.of());

        assertThat(scope).isNotNull();
        assertThat(scope.kbGroups()).containsEntry(10L, List.of("kb-1"))
                .containsEntry(20L, List.of("kb-2"));
    }

    @Test
    @DisplayName("空范围：无 kb/knowledge/tag 且 none 模式 → null")
    void emptyScopeReturnsNull() throws Exception {
        assertThat(resolver.resolve(cfg("{}"), List.of(), List.of(), List.of())).isNull();
    }

    private static Map<String, Object> row(String id, long tenantId) {
        return Map.of("id", id, "tenantId", tenantId);
    }
}
