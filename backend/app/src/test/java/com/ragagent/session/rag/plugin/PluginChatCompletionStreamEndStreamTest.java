package com.ragagent.session.rag.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.agentengine.api.AgentFinalAnswerData;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.session.rag.AnswerState;
import com.ragagent.session.rag.PipelineState;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 异常/超时收束补的终态帧必须带 outcome=FAILED——它只表示流关闭，不是业务成功。 */
class PluginChatCompletionStreamEndStreamTest {

    @Test
    void abnormalEndMarksOutcomeFailed() {
        EventBusInterface bus = mock(EventBusInterface.class);

        PluginChatCompletionStream.emitTerminalAnswer(bus, mock(PipelineState.class),
                "a-1", new AtomicBoolean(false), true);

        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(bus).emit(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo(EventType.EVENT_AGENT_FINAL_ANSWER);
        AgentFinalAnswerData data = (AgentFinalAnswerData) captor.getValue().getData();
        assertThat(data.getOutcome()).isEqualTo("FAILED");
        assertThat(data.isDone()).isTrue();
    }

    @Test
    void terminalFrameCarriesAggregatedUsage() {
        EventBusInterface bus = mock(EventBusInterface.class);
        PipelineState state = mock(PipelineState.class);
        AnswerState answer = new AnswerState();
        TokenUsage usage = new TokenUsage();
        usage.setPromptTokens(10);
        usage.setCompletionTokens(5);
        usage.setTotalTokens(15);
        answer.setUsage(usage);
        when(state.getAnswer()).thenReturn(answer);

        PluginChatCompletionStream.emitTerminalAnswer(bus, state, "a-2",
                new AtomicBoolean(false), false);

        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(bus).emit(captor.capture());
        AgentFinalAnswerData data = (AgentFinalAnswerData) captor.getValue().getData();
        assertThat(data.getUsage()).isNotNull();
        assertThat(data.getUsage().getTotalTokens()).isEqualTo(15);
    }
}
