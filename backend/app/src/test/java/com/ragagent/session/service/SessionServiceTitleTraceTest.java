package com.ragagent.session.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.knowledge.api.catalog.KnowledgeCatalogPort;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.repository.MessageRepository;
import com.ragagent.session.repository.MessageSuggestionRepository;
import com.ragagent.session.repository.SessionRepository;
import com.ragagent.websearch.api.WebSearchTempStatePort;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 会话标题调用的观测关联字段。 */
class SessionServiceTitleTraceTest {

    @Test
    void titleChatCarriesPurposeSessionAndAssistantMessage() {
        SessionRepository sessions = mock(SessionRepository.class);
        ModelRuntime models = mock(ModelRuntime.class);
        ConversationProperties properties = mock(ConversationProperties.class);
        CapturingChatClient chat = new CapturingChatClient();
        when(models.getChatModel("model-1")).thenReturn(chat);
        when(properties.getGenerateSessionTitlePrompt()).thenReturn("Generate a title");
        SessionService service = new SessionService(sessions, mock(MessageRepository.class),
                mock(MessageSuggestionRepository.class), mock(KnowledgeCatalogPort.class),
                mock(ModelCatalogReader.class), models, properties, mock(WebSearchTempStatePort.class));
        Session session = new Session();
        session.setId("session-1");
        session.setTitle("");
        Message user = new Message();
        user.setRole(Message.ROLE_USER);
        user.setContent("问题");

        String title = service.generateTitle(session, List.of(user), "model-1", "assistant-1");

        assertEquals("短标题", title);
        assertEquals("session_title", chat.options.getCallPurpose());
        assertEquals("session-1", chat.options.getTraceSessionId());
        assertEquals("assistant-1", chat.options.getTraceMessageId());
    }

    private static final class CapturingChatClient implements LlmChatClient {
        private ChatOptions options;

        @Override
        public ChatResponse chat(List<ChatMessage> messages, ChatOptions options) {
            this.options = options;
            ChatResponse response = new ChatResponse();
            response.setContent("短标题");
            return response;
        }

        @Override
        public ChatStream chatStream(List<ChatMessage> messages, ChatOptions options) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getModelName() {
            return "test-model";
        }

        @Override
        public String getModelId() {
            return "model-1";
        }
    }
}
