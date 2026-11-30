package com.ragagent.agentengine;

import com.ragagent.agentengine.domain.AgentState;
import com.ragagent.framework.tracing.langfuse.Span;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatTool;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一次 {@code execute} 的运行上下文：会话/消息身份、可变消息与工具列表、状态、
 * 终态门与顶层 Langfuse span。
 *
 * <p>只装数据与终态门；不持有 AgentEngine，主循环经参数接收本对象。</p>
 */
final class AgentRunContext {

    final String sessionId;
    final String messageId;
    final String query;
    final AgentState state = new AgentState();
    final AgentEngine.MsgRef messages;
    final List<String> imageUrls;
    final AtomicBoolean completionEmitted = new AtomicBoolean(false);
    final Instant startTime = Instant.now();
    final Span span;

    List<ChatTool> tools;

    AgentRunContext(String sessionId, String messageId, String query,
                    List<ChatMessage> messages, List<ChatTool> tools,
                    List<String> imageUrls, Span span) {
        this.sessionId = sessionId;
        this.messageId = messageId;
        this.query = query;
        this.messages = new AgentEngine.MsgRef(messages);
        this.tools = tools;
        this.imageUrls = imageUrls == null ? List.of() : imageUrls;
        this.span = span;
        state.setRoundSteps(new ArrayList<>());
        state.setKnowledgeRefs(new ArrayList<>());
        state.setComplete(false);
        state.setCurrentRound(0);
    }
}
