package com.ragagent.session.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.auth.service.tenant.TenantService;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeContentWritePort;
import com.ragagent.knowledge.api.catalog.KnowledgeDeletePort;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.retrieval.api.HybridSearchPort;
import com.ragagent.session.conversation.ChatHistoryKnowledgeService;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.repository.MessageRepository;
import com.ragagent.session.repository.MessageSuggestionRepository;
import com.ragagent.session.repository.SessionRepository;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 聊天历史 KB 索引的验收：
 * think 剥离、Q/A 全空短路、配置三要素不全跳过、passage 文案逐字、knowledge_id
 * 回写（无 session_id 条件）、失败只警告不抛。
 */
class MessageServiceChatHistoryIndexTest {

    private static final long TENANT = 10002L;
    private static final String SESSION_ID = "5001";
    private static final String MESSAGE_ID = "101";
    private static final long MESSAGE_PK = 101L;
    private static final long KNOWLEDGE_PK = 1001L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private MessageRepository messageRepository;
    private TenantService tenantService;
    private KnowledgeContentWritePort contentWrite;
    private MessageService service;

    @BeforeEach
    void setUp() {
        messageRepository = mock(MessageRepository.class);
        tenantService = mock(TenantService.class);
        contentWrite = mock(KnowledgeContentWritePort.class);
        service = new MessageService(
                mock(SessionRepository.class),
                messageRepository,
                mock(MessageSuggestionRepository.class),
                new ChatHistoryKnowledgeService(mock(KnowledgeDeletePort.class),
                        mock(KnowledgeBaseReadPort.class), contentWrite),
                tenantService,
                mock(HybridSearchPort.class),
                mock(ModelRuntime.class));
        TenantContext.set(TENANT, null, null, false, "u-1", false);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void tenantWith(ObjectNode chatHistory) {
        // 自 A③ 起租户配置经 L1 端口读（TenantConfigLookup），不再取实体
        when(tenantService.chatHistoryConfig(TENANT)).thenReturn(chatHistory);
    }

    private static ObjectNode configured(String embeddingModelId, String kbId) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("enabled", true);
        n.put("embeddingModelId", embeddingModelId);
        n.put("knowledgeBaseId", kbId);
        return n;
    }

    private static KnowledgeRowView knowledge(String id) {
        KnowledgeRowView k = new KnowledgeRowView();
        k.setId(id);
        return k;
    }

    @Test
    void indexesPairWithThinkStrippedAndLinksMessage() {
        tenantWith(configured("emb-1", "kb-1"));
        when(contentWrite.createFromPassageSync(eq("kb-1"), anyList(), eq("")))
                .thenReturn(knowledge("1001"));

        service.indexMessageToKb("问题", "先想一下<think>中间推理</think>最终答案", MESSAGE_ID, SESSION_ID);

        // passage 文案：剥 think 后去除首尾空白，userQuery 保持原样
        verify(contentWrite).createFromPassageSync("kb-1",
                List.of("[Session: 5001]\nQ: 问题\nA: 先想一下最终答案"), "");
        verify(messageRepository).updateKnowledgeId(MESSAGE_PK, KNOWLEDGE_PK);
    }

    @Test
    void blankPairIsSkippedBeforeAnyLookup() {
        tenantWith(configured("emb-1", "kb-1"));

        service.indexMessageToKb("   ", "<think>只剥到这里</think>", MESSAGE_ID, SESSION_ID);

        verifyNoInteractions(contentWrite);
        verifyNoInteractions(messageRepository);
    }

    @Test
    void unconfiguredTenantSkipsIndexing() {
        // enabled 但缺 embedding 模型 → 三要素不全，视为未配置
        ObjectNode n = MAPPER.createObjectNode();
        n.put("enabled", true);
        n.put("embeddingModelId", "");
        n.put("knowledgeBaseId", "kb-1");
        tenantWith(n);

        service.indexMessageToKb("q", "a", MESSAGE_ID, SESSION_ID);

        verifyNoInteractions(contentWrite);
    }

    @Test
    void creationFailureOnlyWarns() {
        tenantWith(configured("emb-1", "kb-1"));
        when(contentWrite.createFromPassageSync(anyString(), anyList(), anyString()))
                .thenThrow(new RuntimeException("段落 1 包含非法内容"));

        assertThatCode(() -> service.indexMessageToKb("q", "a", MESSAGE_ID, SESSION_ID))
                .doesNotThrowAnyException();
        verify(messageRepository, never()).updateKnowledgeId(anyLong(), anyLong());
    }

    @Test
    void knowledgeIdWritebackFailureOnlyWarns() {
        tenantWith(configured("emb-1", "kb-1"));
        when(contentWrite.createFromPassageSync(anyString(), anyList(), anyString()))
                .thenReturn(knowledge("1001"));
        doThrow(new RuntimeException("db down"))
                .when(messageRepository).updateKnowledgeId(MESSAGE_PK, KNOWLEDGE_PK);

        assertThatCode(() -> service.indexMessageToKb("q", "a", MESSAGE_ID, SESSION_ID))
                .doesNotThrowAnyException();
    }
}
