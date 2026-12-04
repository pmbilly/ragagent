package com.ragagent.agentengine.react;

import com.ragagent.agentengine.compaction.CompactionOverflow;
import com.ragagent.agentengine.consts.AgentConsts;
import com.ragagent.agentengine.tool.runtime.MessageSanitizer;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.ChatTool;
import com.ragagent.modelruntime.api.ModelContextStream;
import com.ragagent.modelruntime.api.StreamResponse;
import com.ragagent.modelruntime.api.ToolCall;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ReAct「Think」段的协作者：LLM 流式调用与事件直播——流消费与停顿看门狗、
 * 瞬态重试与压缩重试、思考/答案通道拆分直播。
 *
 * <p>持有 {@link AgentEngine} 回引以访问引擎字段与跨段协作
 * （压缩走 observe、兜底合成走 finalize）；本类不得独立实例化。</p>
 */
final class ThinkPhase {

    private static final Logger log = LoggerFactory.getLogger(ThinkPhase.class);

    private final AgentEngine engine;

    ThinkPhase(AgentEngine engine) {
        this.engine = engine;
    }

    /** 流式 LLM 调用的累计输出。 */
    static final class StreamLLMResult {
        String content = "";
        String reasoningContent = "";
        List<ToolCall> toolCalls;
        TokenUsage usage;
        String finishReason = "";
        String streamError = "";
    }

    /** think 阶段的分片发射回调。 */
    interface ThinkChunkEmitter {
        void accept(StreamResponse chunk, String fullContent);
    }

    /**
     * LLM 流经 EventBus 直发。emit 为 null 只累计不发射。
     * 流错误（含停顿）→ 抛 {@link AgentEngineException}（message = "LLM stream error: ..."）。
     */
    StreamLLMResult streamLLMToEventBus(List<ChatMessage> messages, ChatOptions opts,
            ThinkChunkEmitter emit) {
        return ModelStreamPump.pump(messages, opts, emit, new ThinkPumpRuntime(engine));
    }



    /**
     * 一轮 ReAct 的 LLM 调用（瞬态重试 + 优雅降级）。
     * 返回 null = 优雅降级成功（state.IsComplete 已置位）。
     */
    ChatResponse callLLMWithRetry(AgentEngine.MsgRef messagesRef, List<ChatTool> tools,
            AgentState state, String query, int iteration, String sessionId) {
        int round = iteration + 1;
        List<ChatMessage> messages = messagesRef.items;

        final int maxDetailMsgs = 4;
        log.info("[Agent][Round-{}] Calling LLM: {} messages, {} tools, tenantId={}", round, messages.size(),
                tools.size(), TenantContext.currentTenantId());
        int startIdx = 0;
        if (messages.size() > maxDetailMsgs) {
            startIdx = messages.size() - maxDetailMsgs;
            log.debug("[Agent][Round-{}] (skipping msg[0..{}], already logged in prior rounds)",
                    round, startIdx - 1);
        }
        for (int i = startIdx; i < messages.size(); i++) {
            ChatMessage msg = messages.get(i);
            if ("tool".equals(msg.getRole())) {
                log.debug("[Agent][Round-{}] msg[{}]: role=tool, name={}, len={}",
                        round, i, msg.getName(), msg.getContent().length());
            } else if (msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
                List<String> tcNames = new ArrayList<>();
                for (ToolCall tc : msg.getToolCalls()) {
                    tcNames.add(tc.getFunction().getName());
                }
                log.debug("[Agent][Round-{}] msg[{}]: role={}, len={}, tool_calls={}",
                        round, i, msg.getRole(), msg.getContent().length(), tcNames);
            } else {
                String preview = msg.getContent();
                if (preview.length() > 100) {
                    preview = preview.substring(0, 100) + "...";
                }
                log.debug("[Agent][Round-{}] msg[{}]: role={}, len={}, content={}",
                        round, i, msg.getRole(), msg.getContent().length(), preview);
            }
        }
        log.info("[PIPELINE] stage=Agent action=think_start iteration={} round={} tool_cnt={}",
                iteration, round, tools.size());

        // 发送前清洗（修连续角色、孤儿工具结果）
        messages = MessageSanitizer.sanitizeMessages(messages);

        ChatResponse response = null;
        AgentEngineException error = null;
        try {
            response = streamThinkingToEventBus(messages, tools, iteration, sessionId);
        } catch (AgentEngineException e) {
            // 用户停止导致的取消不是模型失败：让 ReAct 迭代按取消收束，不进入重试/报错路径。
            if (engine.pollCancellation() != null) {
                log.info("[Agent][Round-{}] LLM call canceled by user; stopping iteration", round);
                return null;
            }
            error = e;
        }

        // 因体积被拒的请求既非瞬态也非致命：压缩一次再重试。
        if (error != null && !engine.overflowRecovered
                && CompactionOverflow.isOverflowError(error.getMessage() == null ? "" : error.getMessage())) {
            engine.overflowRecovered = true;
            log.warn("[Agent][Round-{}] Provider rejected the request as too large; compacting and retrying once", round, error);
            // 引擎的副本保持未清洗。清洗会并掉连续同角色消息，而摘要是条 user 消息、
            // 可能紧贴真用户消息——并掉会把活对话折进摘要信封，下次压缩读不出来。
            List<ChatMessage> compacted = engine.observe.forceCompaction(messages, round);
            messagesRef.items = compacted;
            messages = MessageSanitizer.sanitizeMessages(compacted);
            engine.budget.recordSentCount(compacted.size());
            try {
                response = streamThinkingToEventBus(messages, tools, iteration, sessionId);
                error = null;
            } catch (AgentEngineException e) {
                error = e;
            }
        }

        if (error != null && AgentConsts.isTransientError(
                error.getMessage() == null ? "" : error.getMessage())) {
            // 瞬态错误（超时/限流/服务器错误）最多重试 MAX_LLM_RETRIES 次。
            for (int retry = 1; retry <= AgentConsts.MAX_LLM_RETRIES; retry++) {
                long retryDelayMs = retry * 1000L;
                log.warn("[Agent][Round-{}] LLM transient error (attempt {}/{}), retrying in {}ms", round, retry, AgentConsts.MAX_LLM_RETRIES, retryDelayMs, error);
                try {
                    Thread.sleep(retryDelayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new AgentEngineException("context canceled");
                }
                try {
                    response = streamThinkingToEventBus(messages, tools, iteration, sessionId);
                    error = null;
                } catch (AgentEngineException e) {
                    error = e;
                }
                if (error == null || !AgentConsts.isTransientError(
                        error.getMessage() == null ? "" : error.getMessage())) {
                    break;
                }
            }
        }
        if (error != null) {
            log.error("[Agent][Round-{}] LLM call failed", round, error);
            log.info("[PIPELINE] stage=Agent action=think_failed iteration={} error=\"\"", iteration, error);

            // 优雅降级：有历史工具结果时从它们合成最终答案，而不是全丢。
            int totalTC = AgentRunTelemetry.countTotalToolCalls(state.getRoundSteps());
            if (totalTC > 0) {
                log.warn("[Agent] LLM failed but have {} steps with {} tool calls — attempting final answer synthesis from existing results",
                        state.getRoundSteps().size(), totalTC);
                log.warn("[PIPELINE] stage=Agent action=llm_failed_synthesizing steps={} tool_calls={}",
                        state.getRoundSteps().size(), totalTC);
                try {
                    engine.finalize.streamFinalAnswerToEventBus(query, state, sessionId, messages);
                } catch (RuntimeException synthErr) {
                    log.error("[Agent] Final answer synthesis also failed", synthErr);
                    throw new AgentEngineException("LLM call failed: " + error.getMessage()
                            + " (synthesis also failed: " + synthErr.getMessage() + ")");
                }
                state.setComplete(true);
                return null; // 优雅降级成功
            }

            throw new AgentEngineException("LLM call failed: " + error.getMessage(), error);
        }

        log.info("[PIPELINE] stage=Agent action=think_result iteration={} finish_reason={} tool_calls={} content_len={}",
                iteration, response.getFinishReason(),
                response.getToolCalls() == null ? 0 : response.getToolCalls().size(),
                response.getContent().length());

        if (response.getToolCalls() != null && !response.getToolCalls().isEmpty()) {
            List<String> tcNames = new ArrayList<>();
            for (ToolCall tc : response.getToolCalls()) {
                tcNames.add(tc.getFunction().getName());
            }
            log.info("[Agent][Round-{}] LLM responded: finish={}, content={} chars, tools={}",
                    round, response.getFinishReason(), response.getContent().length(), tcNames);
        } else {
            log.info("[Agent][Round-{}] LLM responded: finish={}, content={} chars, tool_calls=0",
                    round, response.getFinishReason(), response.getContent().length());
            if (AgentEngine.isNaturalStopFinishReason(response.getFinishReason())) {
                log.info("[Agent][Round-{}] Natural-stop candidate detected (finish={}, tool_calls=0, content={} chars)",
                        round, response.getFinishReason(), response.getContent().length());
            }
        }
        if (!response.getContent().isEmpty()) {
            String preview = response.getContent();
            if (preview.length() > 300) {
                preview = preview.substring(0, 300) + "...";
            }
            log.debug("[Agent][Round-{}] LLM content preview:\n{}", round, preview);
        }

        return response;
    }

    /**
     * 思考过程流经 EventBus：pending/progress 工具事件、
     * thinking 通道与内联 think 拆分、答案直播。
     */
    ChatResponse streamThinkingToEventBus(List<ChatMessage> messages, List<ChatTool> tools,
            int iteration, String sessionId) {
        return new ThinkAnswerStreamer(new ThinkAnswerStreamer.Runtime() {
            @Override
            public int completionBudget(List<ChatMessage> input) {
                return engine.budget.clampCompletionBudgetToContext(
                        engine.budget.estimator().estimateMessages(input));
            }

            @Override
            public double temperature() {
                return engine.config.getTemperature();
            }

            @Override
            public Boolean thinking() {
                return engine.config.getThinking();
            }

            @Override
            public void emit(Event event) {
                engine.eventBus.emit(event);
            }

            @Override
            public StreamLLMResult pump(List<ChatMessage> input, ChatOptions opts,
                    ThinkChunkEmitter emit) {
                return ThinkPhase.this.streamLLMToEventBus(input, opts, emit);
            }
        }, sessionId, iteration, tools).stream(messages);
    }

    static final class ThinkPumpRuntime implements ModelStreamPump.Runtime {

    private final AgentEngine engine;

    ThinkPumpRuntime(AgentEngine engine) {
        this.engine = engine;
    }
        @Override
        public List<ChatMessage> encode(List<ChatMessage> messages) {
            return engine.modelContext.encodeMessages(messages);
        }

        @Override
        public ChatStream openStream(List<ChatMessage> messages, ChatOptions opts) {
            return engine.chatModel.chatStream(messages, opts);
        }

        @Override
        public ModelContextStream newDecoder() {
            return engine.modelContext.streamDecoder();
        }

        @Override
        public Duration stallTimeout() {
            return engine.budget.llmStallTimeout();
        }

        @Override
        public String cancellation() {
            return engine.pollCancellation();
        }

        @Override
        public void decodeToolCalls(List<ToolCall> calls) {
            engine.modelContext.decodeToolCalls(calls);
        }

        @Override
        public List<String> orphanResourceHandles(String content) {
            return engine.modelContext.orphanResourceHandles(content);
        }
    }
}
