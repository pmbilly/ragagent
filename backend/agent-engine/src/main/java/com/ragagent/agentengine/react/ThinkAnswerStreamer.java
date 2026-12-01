package com.ragagent.agentengine.react;

import com.ragagent.agentengine.api.AgentFinalAnswerData;
import com.ragagent.agentengine.api.AgentThoughtData;
import com.ragagent.agentengine.api.AgentToolCallData;
import com.ragagent.agentengine.api.ThinkBlocks;
import com.ragagent.agentengine.tool.ToolCallFormatting;
import com.ragagent.agentengine.tool.runtime.ThinkStreamSplitter;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.eventbus.EventIds;
import com.ragagent.framework.stream.ResponseType;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ChatTool;
import com.ragagent.modelruntime.api.StreamResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 一次 Think 的答案/思考直播：pending/progress 工具事件、thinking 通道与内联 think 拆分、
 * 答案流式发射。只经 {@link Runtime} 窄口访问引擎，不持有 AgentEngine。
 *
 * <p>一次实例只服务一次模型调用；流内去重表、splitter 与 thinking/answer 事件 id 都按实例
 * 持有，因此各通道的收尾状态无需在方法间传递。</p>
 */
final class ThinkAnswerStreamer {

    private static final Logger log = LoggerFactory.getLogger(ThinkAnswerStreamer.class);

    interface Runtime {
        int completionBudget(List<ChatMessage> messages);

        double temperature();

        Boolean thinking();

        void emit(Event event);

        ThinkPhase.StreamLLMResult pump(List<ChatMessage> messages, ChatOptions opts,
                                       ThinkPhase.ThinkChunkEmitter emit);
    }

    private final Runtime runtime;
    private final String sessionId;
    private final int iteration;
    private final List<ChatTool> tools;

    private final Map<String, Boolean> pendingToolCalls = new HashMap<>();
    private final Map<String, String> thinkingToolIds = new HashMap<>();
    private final Map<String, Integer> emittedEventTypes = new HashMap<>();
    private final String thinkingId = EventIds.generateEventId("thinking");
    private final String answerId = EventIds.generateEventId("answer");
    private final ThinkStreamSplitter splitter = new ThinkStreamSplitter();
    private final AtomicBoolean thinkingOpen = new AtomicBoolean(false);
    private final AtomicBoolean answerStreamed = new AtomicBoolean(false);

    ThinkAnswerStreamer(Runtime runtime, String sessionId, int iteration, List<ChatTool> tools) {
        this.runtime = runtime;
        this.sessionId = sessionId;
        this.iteration = iteration;
        this.tools = tools;
    }

    ChatResponse stream(List<ChatMessage> messages) {
        ChatOptions opts = chatOptions(messages);
        ThinkPhase.StreamLLMResult llmResult = runtime.pump(messages, opts, this::onChunk);
        log.info("[Agent][Thinking] Iteration-{} completed: content={} chars, tool_calls={}, emitted_events={}",
                iteration + 1, llmResult.content.length(),
                llmResult.toolCalls == null ? 0 : llmResult.toolCalls.size(), emittedEventTypes);
        return buildResponse(llmResult);
    }

    private ChatOptions chatOptions(List<ChatMessage> messages) {
        int budget = runtime.completionBudget(messages);
        log.debug("[Agent][Thinking] Iteration-{}: temp={}, tools={}, thinking={}, max_tokens={}",
                iteration + 1, String.format(Locale.ROOT, "%.2f", runtime.temperature()),
                tools.size(), runtime.thinking(), budget);

        ChatOptions opts = new ChatOptions();
        opts.setTemperature(runtime.temperature());
        opts.setMaxCompletionTokens(budget);
        opts.setTools(tools);
        opts.setThinking(runtime.thinking());
        opts.setParallelToolCalls(Boolean.TRUE);
        opts.setPromptCacheKey(sessionId);
        return opts;
    }

    /** 分片路由：工具调用进度 → thinking 工具通道 → reasoning 通道 → 答案通道。 */
    private void onChunk(StreamResponse chunk, String fullContent) {
        if (chunk.getResponseType() == ResponseType.TOOL_CALL && chunk.getData() != null) {
            emitToolCallChunk(chunk);
        }

        if (chunk.getResponseType() == ResponseType.THINKING && chunk.getData() != null
                && "thinking_tool".equals(SteerIntake.mapString(chunk.getData(), "source"))) {
            emitThinkingToolChunk(chunk);
            return;
        }

        if (chunk.getResponseType() == ResponseType.THINKING) {
            handleReasoning(chunk);
            return;
        }

        if (chunk.getContent() != null && !chunk.getContent().isEmpty()) {
            handleContent(chunk.getContent());
        }
        if (chunk.isDone()) {
            flushSplitter();
        }
    }

    /** 工具调用的 pending（首见）与 progress（后续参数增量）事件。 */
    private void emitToolCallChunk(StreamResponse chunk) {
        String toolCallId = SteerIntake.mapString(chunk.getData(), "toolCallId");
        String toolName = SteerIntake.mapString(chunk.getData(), "toolName");
        @SuppressWarnings("unchecked")
        Map<String, Object> args = (Map<String, Object>) chunk.getData().get("arguments");

        if (!toolCallId.isEmpty() && !toolName.isEmpty()
                && !pendingToolCalls.containsKey(toolCallId)) {
            pendingToolCalls.put(toolCallId, Boolean.TRUE);
            emittedEventTypes.merge("tool_call_pending", 1, Integer::sum);
            runtime.emit(new Event(toolCallId + "-tool-call-pending",
                    EventType.EVENT_AGENT_TOOL_CALL, sessionId,
                    new AgentToolCallData(toolCallId, toolName, ToolCallFormatting.deepSortedMap(args),
                            iteration, ""), null, ""));
        } else if (!toolCallId.isEmpty() && pendingToolCalls.containsKey(toolCallId)
                && args != null) {
            emittedEventTypes.merge("tool_call_progress", 1, Integer::sum);
            runtime.emit(new Event(toolCallId + "-tool-call-progress",
                    EventType.EVENT_AGENT_TOOL_CALL, sessionId,
                    new AgentToolCallData(toolCallId, toolName, ToolCallFormatting.deepSortedMap(args),
                            iteration, ""), null, ""));
        }
    }

    /** thinking 工具的流式思考内容。 */
    private void emitThinkingToolChunk(StreamResponse chunk) {
        String toolCallId = SteerIntake.mapString(chunk.getData(), "toolCallId");
        String eventId = thinkingToolIds.computeIfAbsent(toolCallId,
                k -> EventIds.generateEventId("thinking-tool"));
        emittedEventTypes.merge("thinking_tool_chunk", 1, Integer::sum);
        runtime.emit(new Event(eventId, EventType.EVENT_AGENT_THOUGHT, sessionId,
                new AgentThoughtData(chunk.getContent(), iteration, false), null, ""));
    }

    /** reasoning_content（独立思考通道，如 DeepSeek V4）→ 思考区；透传切到答案的 Done 标记。 */
    private void handleReasoning(StreamResponse chunk) {
        if (chunk.getContent() != null && !chunk.getContent().isEmpty()) {
            thinkingOpen.set(true);
            emitThought(chunk.getContent(), false);
        } else if (chunk.isDone() && thinkingOpen.get()) {
            emitThought("", true);
            thinkingOpen.set(false);
        }
    }

    /** 纯 content 通道：直播到答案区（乐观渲染为最终答案）；内联  thinking 拆到思考区。 */
    private void handleContent(String content) {
        ThinkStreamSplitter.FeedResult parts = splitter.feed(content);
        if (parts.think() != null && !parts.think().isEmpty()) {
            thinkingOpen.set(true);
            emitThought(parts.think(), false);
        }
        emitAnswer(parts.answer());
    }

    private void flushSplitter() {
        ThinkStreamSplitter.FeedResult parts = splitter.flush();
        if (parts.think() != null && !parts.think().isEmpty()) {
            thinkingOpen.set(true);
            emitThought(parts.think(), false);
        }
        emitAnswer(parts.answer());
        if (thinkingOpen.get()) {
            emitThought("", true);
            thinkingOpen.set(false);
        }
    }

    private void emitThought(String content, boolean done) {
        if ((content == null || content.isEmpty()) && !done) {
            return;
        }
        emittedEventTypes.merge("thought_chunk", 1, Integer::sum);
        runtime.emit(new Event(thinkingId, EventType.EVENT_AGENT_THOUGHT, sessionId,
                new AgentThoughtData(content, iteration, done), null, ""));
    }

    private void emitAnswer(String content) {
        if (content == null || content.isEmpty()) {
            return;
        }
        // 真答案开始前压制纯空白（OpenAI 兼容模型常在 tool_call 块同块夹空换行）；
        // 真答案开播后原样保留全部空白。
        if (!answerStreamed.get() && content.trim().isEmpty()) {
            return;
        }
        // closeThinking：第一个答案分片前发思考 Done，UI 的思考卡翻成"已完成"。
        if (thinkingOpen.get()) {
            emitThought("", true);
            thinkingOpen.set(false);
        }
        answerStreamed.set(true);
        emittedEventTypes.merge("final_answer_chunk", 1, Integer::sum);
        runtime.emit(new Event(answerId, EventType.EVENT_AGENT_FINAL_ANSWER, sessionId,
                new AgentFinalAnswerData(content, false, false), null, ""));
    }

    private ChatResponse buildResponse(ThinkPhase.StreamLLMResult llmResult) {
        // 用 LLM 流的实际 finish_reason 而非硬编码 "stop"；流未报时回退 "stop"。
        String finishReason = llmResult.finishReason;
        if (finishReason == null || finishReason.isEmpty()) {
            finishReason = "stop";
        }

        ChatResponse resp = new ChatResponse();
        resp.setContent(ThinkBlocks.stripThinkBlocks(llmResult.content));
        resp.setReasoningContent(llmResult.reasoningContent);
        resp.setToolCalls(llmResult.toolCalls);
        resp.setFinishReason(finishReason);
        resp.setAnswerStreamed(answerStreamed.get());
        if (answerStreamed.get()) {
            resp.setAnswerEventId(answerId);
        }
        if (llmResult.usage != null) {
            resp.setUsage(llmResult.usage);
        }
        return resp;
    }
}
