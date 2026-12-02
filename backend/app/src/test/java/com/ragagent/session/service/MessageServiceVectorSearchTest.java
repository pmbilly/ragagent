package com.ragagent.session.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.auth.service.tenant.TenantService;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeContentWritePort;
import com.ragagent.knowledge.api.catalog.KnowledgeDeletePort;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.api.RankResult;
import com.ragagent.modelruntime.api.Reranker;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.retrieval.api.HybridSearchPort;
import com.ragagent.retrieval.api.RetrieveEngineException;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.session.conversation.ChatHistoryKnowledgeService;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.domain.message.MessageWithSession;
import com.ragagent.session.dto.MessageSearchResult;
import com.ragagent.session.repository.MessageRepository;
import com.ragagent.session.repository.MessageSuggestionRepository;
import com.ragagent.session.repository.SessionRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 消息搜索的**向量路径**。
 *
 * <p>HybridSearchPort 与仓储全部 mock——这组测试钉的是**管线语义**，
 * 不是 SQL：未配置跳过、vector-only 参数映射、失败降级/上抛的分模式行为、
 * knowledge_id 关联回消息、SessionIDs 过滤、rerank 的阈值/topK/值拷贝语义。</p>
 */
class MessageServiceVectorSearchTest {

    private static final long TENANT = 10002L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private MessageRepository messageRepository;
    private TenantService tenantService;
    private HybridSearchPort hybridSearchService;
    private ModelRuntime modelRuntimeAssembler;
    private MessageService service;

    @BeforeEach
    void setUp() {
        messageRepository = mock(MessageRepository.class);
        tenantService = mock(TenantService.class);
        hybridSearchService = mock(HybridSearchPort.class);
        modelRuntimeAssembler = mock(ModelRuntime.class);
        service = new MessageService(
                mock(SessionRepository.class),
                messageRepository,
                mock(MessageSuggestionRepository.class),
                new ChatHistoryKnowledgeService(mock(KnowledgeDeletePort.class),
                        mock(KnowledgeBaseReadPort.class),
                        mock(KnowledgeContentWritePort.class)),
                tenantService,
                hybridSearchService,
                modelRuntimeAssembler);
        TenantContext.set(TENANT, null, null, false, "u-1", false);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    // ── 夹具 ────────────────────────────────────────────────────────────────

    private static ObjectNode chatHistoryConfig(boolean enabled, String embeddingModelId,
            String kbId) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("enabled", enabled);
        n.put("embeddingModelId", embeddingModelId);
        n.put("knowledgeBaseId", kbId);
        return n;
    }

    private void tenantWith(com.fasterxml.jackson.databind.JsonNode chatHistory,
            com.fasterxml.jackson.databind.JsonNode retrieval) {
        // 自 A③ 起租户配置经 L1 端口读（TenantConfigLookup），不再取实体
        when(tenantService.chatHistoryConfig(TENANT)).thenReturn(chatHistory);
        when(tenantService.retrievalConfig(TENANT)).thenReturn(retrieval);
    }

    private static SearchResult kbHit(String chunkId, String knowledgeId, double score,
            String content) {
        SearchResult r = new SearchResult();
        r.setId(chunkId);
        r.setKnowledgeId(knowledgeId);
        r.setScore(score);
        r.setContent(content);
        return r;
    }

    private static Message message(String id, String sessionId, String requestId, String role,
            String content, String knowledgeId) {
        Message m = new Message();
        m.setId(IdCodec.required(id, "message_id"));
        m.setSessionId(IdCodec.required(sessionId, "session_id"));
        m.setRequestId(requestId);
        m.setRole(role);
        m.setContent(content);
        m.setKnowledgeId(IdCodec.optional(knowledgeId, "knowledge_id"));
        return m;
    }

    private static MessageWithSession mws(Message m, String title) {
        return new MessageWithSession(m, title);
    }

    private void ownedAll(String... sessionIds) {
        Map<String, Boolean> owned = new HashMap<>();
        for (String s : sessionIds) {
            owned.put(s, true);
        }
        when(messageRepository.ownedSessionIds(eq(TENANT), eq("u-1"), anyList()))
                .thenReturn(owned);
    }

    // ── 未配置：向量路径恒空（静默跳过） ────────────────────────────────────

    @Test
    void hybridModeWithoutChatHistoryConfigNeverTouchesTheVectorPath() {
        tenantWith(null, null);
        when(messageRepository.searchMessagesByKeyword(TENANT, "u-1", "spring boot", null, 60))
                .thenReturn(List.of(
                        mws(message("101", "1", "r1", "user", "spring boot tips", null), "S1")));
        when(messageRepository.getMessagesByRequestIds(List.of("r1")))
                .thenReturn(List.of(
                        mws(message("102", "1", "r1", "assistant", "just use search", null),
                                "S1")));
        ownedAll("1");

        MessageSearchResult result = service.searchMessages("spring boot", "hybrid", 20, null);

        verifyNoInteractions(hybridSearchService, modelRuntimeAssembler);
        assertThat(result.getTotal()).isEqualTo(1);
        // hybrid 模式的分值是 RRF 融合分 1/(60+1)；partner 补对的 "" 与 "keyword"
        // 不同 → matchType 升 hybrid（golden 钉过的同款契约）
        assertThat(result.getItems().get(0).getScore()).isEqualTo(1.0 / 61);
        assertThat(result.getItems().get(0).getMatchType()).isEqualTo("hybrid");
    }

    @Test
    void disabledChatHistoryConfigAlsoSkipsVectorSearch() {
        tenantWith(chatHistoryConfig(false, "emb-1", "kb-chat-1"), null);

        MessageSearchResult result = service.searchMessages("q", "vector", 20, null);

        verifyNoInteractions(hybridSearchService);
        assertThat(result.getTotal()).isZero();
    }

    // ── vector 模式：参数映射 + knowledge_id 回映射 + 按分排序 ───────────────

    @Test
    void vectorModeMapsKbHitsToMessagesByKnowledgeIdAndSortsByScore() {
        ObjectNode rc = MAPPER.createObjectNode();
        rc.put("embeddingTopK", 7);
        rc.put("vectorThreshold", 0.25);
        tenantWith(chatHistoryConfig(true, "emb-1", "kb-chat-1"), rc);

        when(hybridSearchService.hybridSearch(eq("kb-chat-1"), any(SearchParams.class)))
                .thenReturn(new ArrayList<>(List.of(
                        kbHit("c1", "1", 0.9, "doc one"),
                        kbHit("c2", "2", 0.7, "doc two"))));
        // 库序故意与分数序相反——结果必须按 KB 分数降序重排
        when(messageRepository.getMessagesByKnowledgeIds(List.of("1", "2")))
                .thenReturn(List.of(
                        mws(message("202", "1", "", "assistant", "answer two", "2"), "S1"),
                        mws(message("201", "1", "", "user", "question one", "1"), "S1")));
        ownedAll("1");

        MessageSearchResult result = service.searchMessages("question", "vector", 20, null);

        // vector-only 参数逐字段钉住
        ArgumentCaptor<SearchParams> captor = ArgumentCaptor.forClass(SearchParams.class);
        verify(hybridSearchService).hybridSearch(eq("kb-chat-1"), captor.capture());
        SearchParams sp = captor.getValue();
        assertThat(sp.getQueryText()).isEqualTo("question");
        assertThat(sp.getMatchCount()).isEqualTo(7);
        assertThat(sp.getVectorThreshold()).isEqualTo(0.25);
        assertThat(sp.isDisableKeywordsMatch()).isTrue();
        assertThat(sp.isDisableVectorMatch()).isFalse();
        // rerankModelId 为空 → 不取模型，直接返回
        verifyNoInteractions(modelRuntimeAssembler);

        assertThat(result.getTotal()).isEqualTo(2);
        assertThat(result.getItems().get(0).getScore()).isEqualTo(0.9);
        assertThat(result.getItems().get(0).getMatchType()).isEqualTo("vector");
        assertThat(result.getItems().get(0).getSessionId()).isEqualTo("1");
        assertThat(result.getItems().get(0).getSessionTitle()).isEqualTo("S1");
        assertThat(result.getItems().get(0).getQueryContent()).isEqualTo("question one");
        assertThat(result.getItems().get(1).getScore()).isEqualTo(0.7);
        assertThat(result.getItems().get(1).getAnswerContent()).isEqualTo("answer two");
        // 所有权复核按剩余会话 id 收窄
        verify(messageRepository).ownedSessionIds(eq(TENANT), eq("u-1"), anyList());
    }

    // ── 失败路径：vector 上抛、hybrid 降级 ──────────────────────────────────

    @Test
    void vectorModePropagatesKbSearchFailure() {
        tenantWith(chatHistoryConfig(true, "emb-1", "kb-chat-1"), null);
        when(hybridSearchService.hybridSearch(eq("kb-chat-1"), any(SearchParams.class)))
                .thenThrow(new RetrieveEngineException(RetrieveEngineException.Kind.VECTOR_STORE_UNAVAILABLE,
                        "kb engine offline"));

        assertThatThrownBy(() -> service.searchMessages("q", "vector", 20, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("KB hybrid search failed: kb engine offline");
        // vector 模式不做关键词兜底：失败直接上抛
        verify(messageRepository, never()).searchMessagesByKeyword(anyLong(), anyString(),
                anyString(), anyList(), anyInt());
    }

    @Test
    void hybridModeFallsBackToKeywordOnlyWhenKbSearchFails() {
        tenantWith(chatHistoryConfig(true, "emb-1", "kb-chat-1"), null);
        when(hybridSearchService.hybridSearch(eq("kb-chat-1"), any(SearchParams.class)))
                .thenThrow(new RetrieveEngineException(RetrieveEngineException.Kind.VECTOR_STORE_UNAVAILABLE,
                        "kb engine offline"));
        when(messageRepository.searchMessagesByKeyword(TENANT, "u-1", "q", null, 60))
                .thenReturn(List.of(
                        mws(message("101", "1", "r1", "user", "q body", null), "S1")));
        when(messageRepository.getMessagesByRequestIds(List.of("r1"))).thenReturn(List.of());
        ownedAll("1");

        MessageSearchResult result = service.searchMessages("q", "hybrid", 20, null);

        assertThat(result.getTotal()).isEqualTo(1);
        // hybrid 分值 = RRF 1/(60+1)（keyword 线性分值只出现在 keyword 模式）
        assertThat(result.getItems().get(0).getScore()).isEqualTo(1.0 / 61);
        assertThat(result.getItems().get(0).getMatchType()).isEqualTo("keyword");
    }

    // ── SessionIDs 过滤只保留指定会话的向量命中 ─────────────────────────────

    @Test
    void sessionFilterRestrictsVectorHitsToGivenSessions() {
        tenantWith(chatHistoryConfig(true, "emb-1", "kb-chat-1"), null);
        when(hybridSearchService.hybridSearch(eq("kb-chat-1"), any(SearchParams.class)))
                .thenReturn(new ArrayList<>(List.of(
                        kbHit("c1", "1", 0.9, "d1"),
                        kbHit("c2", "2", 0.7, "d2"))));
        when(messageRepository.getMessagesByKnowledgeIds(List.of("1", "2")))
                .thenReturn(List.of(
                        mws(message("201", "1", "", "user", "a1", "1"), "S1"),
                        mws(message("202", "2", "", "user", "b2", "2"), "S2")));
        ownedAll("2");

        MessageSearchResult result = service.searchMessages("q", "vector", 20, List.of("2"));

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getItems().get(0).getSessionId()).isEqualTo("2");
        assertThat(result.getItems().get(0).getScore()).isEqualTo(0.7);
        // 归属复核只查过滤后剩下的会话（sessionIDs 从过滤后的 items 里收集）
        verify(messageRepository).ownedSessionIds(TENANT, "u-1", List.of("2"));
    }

    // ── rerank：阈值过滤 + topK 截断 + 分值替换（值拷贝不改原命中） ──────────

    @Test
    void rerankModelFiltersByThresholdTopKAndReplacesScores() {
        ObjectNode rc = MAPPER.createObjectNode();
        // 0 → 有效缺省：EmbeddingTopK=50、VectorThreshold=0.15（GetEffective* 语义）
        rc.put("embeddingTopK", 0);
        rc.put("vectorThreshold", 0);
        rc.put("rerankModelId", "rr-1");
        rc.put("rerankTopK", 1);
        rc.put("rerankThreshold", 0.5);
        tenantWith(chatHistoryConfig(true, "emb-1", "kb-chat-1"), rc);

        SearchResult hit1 = kbHit("c1", "1", 0.9, "doc one");
        SearchResult hit2 = kbHit("c2", "2", 0.8, "doc two");
        SearchResult hit3 = kbHit("c3", "3", 0.7, "doc three");
        when(hybridSearchService.hybridSearch(eq("kb-chat-1"), any(SearchParams.class)))
                .thenReturn(new ArrayList<>(List.of(hit1, hit2, hit3)));

        Reranker reranker = mock(Reranker.class);
        when(modelRuntimeAssembler.getRerankModel("rr-1")).thenReturn(reranker);
        RankResult rr1 = new RankResult();
        rr1.setIndex(2);
        rr1.setRelevanceScore(0.6);
        RankResult rr2 = new RankResult();
        rr2.setIndex(0);
        rr2.setRelevanceScore(0.4); // < threshold 0.5 → 被滤
        when(reranker.rerank("q", List.of("doc one", "doc two", "doc three")))
                .thenReturn(List.of(rr1, rr2));

        when(messageRepository.getMessagesByKnowledgeIds(List.of("3")))
                .thenReturn(List.of(
                        mws(message("203", "1", "", "assistant", "c3 answer", "3"), "S1")));
        ownedAll("1");

        MessageSearchResult result = service.searchMessages("q", "vector", 20, null);

        // SearchParams 用有效缺省值
        ArgumentCaptor<SearchParams> captor = ArgumentCaptor.forClass(SearchParams.class);
        verify(hybridSearchService).hybridSearch(eq("kb-chat-1"), captor.capture());
        assertThat(captor.getValue().getMatchCount()).isEqualTo(50);
        assertThat(captor.getValue().getVectorThreshold()).isEqualTo(0.15);

        // 重排后只剩 index=2 那条（threshold 滤掉 0.4、topK=1 截断），score 换成重排分
        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getItems().get(0).getScore()).isEqualTo(0.6);
        assertThat(result.getItems().get(0).getMatchType()).isEqualTo("vector");
        assertThat(result.getItems().get(0).getAnswerContent()).isEqualTo("c3 answer");
        // 重排写的是值拷贝：原命中对象的分不被改写
        assertThat(hit1.getScore()).isEqualTo(0.9);
        assertThat(hit3.getScore()).isEqualTo(0.7);
    }

    @Test
    void rerankCallFailureFallsBackToOriginalKbHits() {
        ObjectNode rc = MAPPER.createObjectNode();
        rc.put("rerankModelId", "rr-1");
        tenantWith(chatHistoryConfig(true, "emb-1", "kb-chat-1"), rc);

        when(hybridSearchService.hybridSearch(eq("kb-chat-1"), any(SearchParams.class)))
                .thenReturn(new ArrayList<>(List.of(
                        kbHit("c1", "1", 0.9, "d1"),
                        kbHit("c2", "2", 0.7, "d2"))));
        Reranker reranker = mock(Reranker.class);
        when(modelRuntimeAssembler.getRerankModel("rr-1")).thenReturn(reranker);
        when(reranker.rerank(anyString(), anyList()))
                .thenThrow(new RuntimeException("rerank endpoint down"));

        when(messageRepository.getMessagesByKnowledgeIds(List.of("1", "2")))
                .thenReturn(List.of(
                        mws(message("201", "1", "", "user", "a1", "1"), "S1"),
                        mws(message("202", "1", "", "assistant", "b2", "2"), "S1")));
        ownedAll("1");

        MessageSearchResult result = service.searchMessages("q", "vector", 20, null);

        // Rerank 失败只告警不抛：两条原始命中原样走完管线
        assertThat(result.getTotal()).isEqualTo(2);
        assertThat(result.getItems().get(0).getScore()).isEqualTo(0.9);
        assertThat(result.getItems().get(1).getScore()).isEqualTo(0.7);
    }
}
