package com.ragagent.session.service.suggestion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.agentmanagement.api.AgentSuggestionPort;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tracing.langfuse.LangfuseAttributes;
import com.ragagent.framework.tracing.langfuse.LangfuseConfig;
import com.ragagent.framework.tracing.langfuse.LangfuseTestSupport;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.domain.message.MessageSuggestionSet;
import com.ragagent.session.repository.MessageSuggestionRepository;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 追问建议的并发入口去重与追踪归属。 */
class MessageSuggestionTraceTest {

    private LangfuseTestSupport.Recording recording;

    @BeforeEach
    void setUp() {
        recording = LangfuseTestSupport.start(new LangfuseConfig(
                true, "http://localhost:1", "pk", "sk", 1, 100, 2048,
                1000, "", "dev", 1.0, false));
        TenantContext.set(7L, null, null, false, "user-1", false);
    }

    @AfterEach
    void tearDown() {
        recording.close();
        TenantContext.clear();
    }

    @Test
    void duplicateEnsureReusesResultWithoutCreatingAnotherTrace() {
        MessageService messages = mock(MessageService.class);
        MessageSuggestionRepository repository = mock(MessageSuggestionRepository.class);
        Message message = new Message();
        message.setRole(Message.ROLE_ASSISTANT);
        message.setCompleted(true);
        message.setContent("回答");
        when(messages.getMessage("session-1", "assistant-1")).thenReturn(message);

        MessageSuggestionSet acquired = new MessageSuggestionSet();
        acquired.setQuestions(List.of());
        MessageSuggestionSet existing = new MessageSuggestionSet();
        existing.setStatus(MessageSuggestionSet.STATUS_SUPPRESSED);
        existing.setQuestions(List.of());
        when(repository.acquireGeneration(any(), eq(false)))
                .thenReturn(new MessageSuggestionRepository.AcquireResult(acquired, true))
                .thenReturn(new MessageSuggestionRepository.AcquireResult(existing, false));
        MessageSuggestionService service = new MessageSuggestionService(repository, messages,
                mock(ModelRuntime.class), mock(AgentSuggestionPort.class));

        MessageSuggestionSet first = service.ensureFollowUps("session-1", "assistant-1", false);
        MessageSuggestionSet second = service.ensureFollowUps("session-1", "assistant-1", false);

        assertSame(acquired, first);
        assertSame(existing, second);
        verify(repository).save(acquired);
        assertEquals(2, recording.spans().size());
        LangfuseTestSupport.SpanView span = recording.spans().get(0);
        LangfuseTestSupport.SpanView root = recording.spans().get(1);
        assertEquals("follow_up.suggestions", span.name());
        assertEquals("session-1", root.attributes().get(LangfuseAttributes.ATTR_SESSION_ID));
        String rootMetadata = root.attributes().get(LangfuseAttributes.ATTR_TRACE_METADATA);
        assertTrue(rootMetadata.contains("\"messageId\":\"assistant-1\""));
        assertTrue(rootMetadata.contains("\"sessionId\":\"session-1\""));
    }
}
