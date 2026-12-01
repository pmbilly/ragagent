package com.ragagent.agentengine.react;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.agentengine.tool.ToolRegistry;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventType;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 用户停止打断模型请求时，引擎必须按取消收束，而不是误报模型失败。 */
class AgentEngineCancellationTest {

    @Test
    @DisplayName("停止打断模型请求：不发 error 事件，按取消收束")
    void stopDuringStreamStartIsCancellationNotError() {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        LlmChatClient chat = new LlmChatClient() {
            @Override
            public ChatResponse chat(List<ChatMessage> messages, ChatOptions options) {
                throw new UnsupportedOperationException("non-stream path not used");
            }

            @Override
            public ChatStream chatStream(List<ChatMessage> messages, ChatOptions options) {
                // 模拟 stop 处理器：先置取消探针，再打断发送中的 HTTP 请求。
                cancelled.set(true);
                throw BizException.of(ModelRuntimeCode.REQUEST_INTERRUPTED, 500);
            }

            @Override
            public String getModelName() {
                return "cancel-test-model";
            }

            @Override
            public String getModelId() {
                return "cancel-test-model-id";
            }
        };

        AgentConfig cfg = new AgentConfig();
        cfg.setMaxIterations(10);
        AgentEngine engine = new AgentEngine(cfg, chat, new ToolRegistry(), null,
                new AgentRunInputs(null, null), "test-session", "CUSTOM_AGENT_TEMPLATE",
                Engine46bStubSupport.contextFactory());
        engine.setCancellationSource(() -> cancelled.get() ? "context canceled" : null);

        List<Event> errors = new ArrayList<>();
        engine.getBusForTest().on(EventType.EVENT_ERROR, errors::add);

        AgentState state = engine.execute("sess-1", "msg-1", "q",
                Engine46bStubSupport.emptyMessages());

        assertThat(errors).as("用户停止不得冒出模型错误帧").isEmpty();
        assertThat(state.isComplete()).isFalse();
    }
}
