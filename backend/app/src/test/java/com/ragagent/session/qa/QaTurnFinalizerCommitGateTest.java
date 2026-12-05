package com.ragagent.session.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ragagent.agentengine.api.AgentStep;
import com.ragagent.agentengine.api.AgentToolCall;
import com.ragagent.memory.api.MemoryAccess;
import com.ragagent.modelruntime.api.ToolResult;
import com.ragagent.session.attachment.TemporaryDocumentService;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.qa.suggestion.MessageSuggestionService;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * A2：全轮一次性提交门（完成收尾幂等 + 更新失败短路）。
 *
 * <p>收尾有多个并发入口（STOP watcher / HTTP 消费 / runner finally）——只有完成态 CAS
 * 的**赢家**才许启动 KB 索引 / 追问建议 / 记忆蒸馏；消息更新失败时必须短路，
 * 否则会产生重复 knowledge 与孤立产物。</p>
 */
class QaTurnFinalizerCommitGateTest {

    private final MessageService messageService = mock(MessageService.class);
    private final MessageSuggestionService suggestionService = mock(MessageSuggestionService.class);
    private final MemoryAccess memoryExtraction = mock(MemoryAccess.class);
    private final QaTurnFinalizer finalizer = new QaTurnFinalizer(mock(SessionService.class),
            messageService, suggestionService, mock(TemporaryDocumentService.class), memoryExtraction,
            null);

    private static Message assistantMessage() {
        Message m = new Message();
        m.setId(201L);
        m.setSessionId(5001L);
        m.setContent("answer");
        m.setModelId(301L);
        return m;
    }

    @Test
    @DisplayName("双收尾只提交一次下游（CAS 输家不发索引/建议/记忆）")
    void downstreamRunsOnceWhenTwoPathsComplete() throws Exception {
        // 第一路赢、第二路输（模拟 STOP watcher 与 runner finally 并发收尾）
        when(messageService.completeMessageOnce(any())).thenReturn(true, false);
        CountDownLatch indexed = new CountDownLatch(1);
        AtomicInteger indexCalls = new AtomicInteger();
        doAnswer(inv -> {
            indexCalls.incrementAndGet();
            indexed.countDown();
            return null;
        }).when(messageService).indexMessageToKb(anyString(), anyString(), anyString(), anyString());

        finalizer.completeAssistantMessage(assistantMessage(), "q", "101", 1L);
        finalizer.completeAssistantMessage(assistantMessage(), "q", "101", 1L);

        assertThat(indexed.await(3, TimeUnit.SECONDS)).as("赢家已启动索引").isTrue();
        assertThat(indexCalls.get()).as("索引只跑一次（输家不得重复起）").isEqualTo(1);
        verify(messageService, times(2)).completeMessageOnce(any());
        verify(messageService, times(1)).updateMessage(any());
        verify(memoryExtraction, times(1)).scheduleExtraction(anyString(), anyString(), anyString());
        // 建议生成也跑在虚拟线程上：必须等待（轮询断言），否则是竞态假红（闸门实测抓到）
        verify(suggestionService, timeout(5_000).times(1))
                .ensureFollowUps(anyString(), anyString(), anyBoolean());
    }

    @Test
    @DisplayName("消息更新失败：短路，不启动索引/建议/记忆")
    void updateFailureBlocksDownstream() {
        doThrow(new RuntimeException("db down")).when(messageService).completeMessageOnce(any());

        finalizer.completeAssistantMessage(assistantMessage(), "q", "101", 1L);

        verify(messageService, never()).updateMessage(any());
        verify(messageService, never()).indexMessageToKb(anyString(), anyString(), anyString(), anyString());
        verify(suggestionService, never()).ensureFollowUps(anyString(), anyString(), anyBoolean());
        verifyNoInteractions(memoryExtraction);
    }

    @Test
    @DisplayName("收尾落库前校正模型拼错的媒体/封面引用")
    void completePersistsCorrectedMediaRefs() {
        when(messageService.completeMessageOnce(any())).thenReturn(true);
        String poster = "local://2/exports/cover-a9dab9c1-89a3-49cc-9324-538f8bf68a8a_86674981054750.jpg";
        ToolResult result = new ToolResult();
        result.setOutput("- poster: " + poster + " (internal ref)\n");
        AgentToolCall call = new AgentToolCall();
        call.setResult(result);
        AgentStep step = new AgentStep();
        step.setToolCalls(List.of(call));

        // 模型把封面文件名拼坏（文档句柄 d4 顶掉 uuid 前缀），真值在工具结果里
        Message message = assistantMessage();
        message.setContent("[play video](local://2/exports/a.mp4 "
                + "\"poster=local://2/exports/cover-d4_86674981054750.jpg\")");
        message.setAgentSteps(List.of(step));

        finalizer.completeAssistantMessage(message, "q", "101", 1L);

        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(messageService).completeMessageOnce(captor.capture());
        assertThat(captor.getValue().getContent()).contains(poster).doesNotContain("cover-d4_");
    }
}
