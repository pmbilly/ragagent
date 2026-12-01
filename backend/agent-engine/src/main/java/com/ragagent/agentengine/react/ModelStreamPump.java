package com.ragagent.agentengine.react;

import com.ragagent.framework.stream.ResponseType;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatStream;
import com.ragagent.modelruntime.api.ModelContextStream;
import com.ragagent.modelruntime.api.StreamResponse;
import com.ragagent.modelruntime.api.ToolCall;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模型流泵：一次 Think 的流消费循环（取消、停顿看门狗、解码、错误收束）。
 *
 * <p>只经 {@link Runtime} 窄口访问引擎能力，不持有 AgentEngine。</p>
 */
final class ModelStreamPump {

    private static final Logger log = LoggerFactory.getLogger(ModelStreamPump.class);

    interface Runtime {
        List<ChatMessage> encode(List<ChatMessage> messages);

        ChatStream openStream(List<ChatMessage> messages, ChatOptions opts);

        ModelContextStream newDecoder();

        Duration stallTimeout();

        String cancellation();

        void decodeToolCalls(List<ToolCall> calls);

        List<String> orphanResourceHandles(String content);
    }

    private ModelStreamPump() {
    }

    static ThinkPhase.StreamLLMResult pump(List<ChatMessage> messages, ChatOptions opts,
            ThinkPhase.ThinkChunkEmitter emit, Runtime runtime) {
        log.debug("[Agent][Stream] Starting LLM stream with {} messages", messages.size());

        // Model-context 编码独占 codec 顺序与临时句柄生命周期。
        List<ChatMessage> encoded = runtime.encode(messages);
        ChatStream stream = openStreamOrNull(runtime, encoded, opts);
        if (stream == null) {
            return new ThinkPhase.StreamLLMResult();
        }

        ThinkPhase.StreamLLMResult result = new ThinkPhase.StreamLLMResult();
        int[] chunkCount = {0};
        Map<String, Integer> responseTypeCounts = new HashMap<>();
        ModelContextStream answerDecoder = runtime.newDecoder();
        ModelContextStream thinkingDecoder = runtime.newDecoder();

        // 看门狗在请求发出前置位——time-to-first-token 也在约束内。
        Duration stallTimeout = runtime.stallTimeout();
        AtomicLong lastChunkAt = new AtomicLong(System.nanoTime());
        AtomicBoolean stalled = new AtomicBoolean(false);

        while (true) {
            // 用户取消 ⇒ 停止消费并**关流**（在 finally）——"停止消费"不等于"取消模型"：
            // 不关会让 provider 连接继续读、并发 permit 继续被占。
            if (runtime.cancellation() != null) {
                log.info("[Agent][Stream] canceled; closing model stream");
                stream.close();
                break;
            }
            StreamResponse chunk = nextChunk(stream, stallTimeout, lastChunkAt, stalled, runtime);
            if (chunk == null) {
                // 停顿看门狗触发：提前离开消费循环 ⇒ 关流（正常读到 done 时不关，
                // 那时生产者已自己收尾）。
                stream.close();
                break;
            }
            lastChunkAt.set(System.nanoTime());
            chunkCount[0]++;
            responseTypeCounts.merge(
                    chunk.getResponseType() == null ? "" : chunk.getResponseType().value(), 1, Integer::sum);

            // 流内错误：内容不进 result.Content（会漏给用户当成答案），但错误块上搭载的
            // 工具调用与 finish_reason 是 provider 断流前已拼好的部分调用，保留供日志与推理。
            if (chunk.getResponseType() == ResponseType.ERROR) {
                result.streamError = chunk.getContent();
                if (chunk.getToolCalls() != null && !chunk.getToolCalls().isEmpty()) {
                    result.toolCalls = chunk.getToolCalls();
                }
                if (chunk.getFinishReason() != null && !chunk.getFinishReason().isEmpty()) {
                    result.finishReason = chunk.getFinishReason();
                }
                if (chunk.isDone()) {
                    break;
                }
                continue;
            }
            if (chunk.getResponseType() == ResponseType.THINKING) {
                chunk.setContent(thinkingDecoder.feed(chunk.getContent()));
                if (chunk.isDone()) {
                    chunk.setContent(chunk.getContent() + thinkingDecoder.flush());
                }
            } else {
                chunk.setContent(answerDecoder.feed(chunk.getContent()));
                if (chunk.isDone()) {
                    chunk.setContent(chunk.getContent() + answerDecoder.flush());
                }
            }
            if (chunk.getToolCalls() != null && !chunk.getToolCalls().isEmpty()) {
                runtime.decodeToolCalls(chunk.getToolCalls());
            }

            if (chunk.getContent() != null && !chunk.getContent().isEmpty()) {
                boolean isExtracted = chunk.getData() != null && chunk.getData().get("source") != null;
                if (!isExtracted) {
                    if (chunk.getResponseType() == ResponseType.THINKING) {
                        result.reasoningContent += chunk.getContent();
                    } else {
                        result.content += chunk.getContent();
                    }
                }
            }

            if (chunk.getToolCalls() != null && !chunk.getToolCalls().isEmpty()) {
                result.toolCalls = chunk.getToolCalls();
            }
            if (chunk.getUsage() != null) {
                result.usage = chunk.getUsage();
            }
            if (chunk.getFinishReason() != null && !chunk.getFinishReason().isEmpty()) {
                result.finishReason = chunk.getFinishReason();
            }

            if (emit != null) {
                emit.accept(chunk, result.content);
            }
            // 流结束标记：done=true 的 ANSWER/ERROR 块（4.0 生产者的终态元素）。
            // THINKING + done=true 是生产者中途补的 thinking-done 标记——该分片
            // 之后流仍开着，后续分片照常消费；这里同样继续。
            if (chunk.isDone() && chunk.getResponseType() != ResponseType.THINKING) {
                break;
            }
        }
        String answerTail = answerDecoder.flush();
        String thinkingTail = thinkingDecoder.flush();
        result.content += answerTail;
        result.reasoningContent += thinkingTail;
        if (emit != null) {
            if (thinkingTail != null && !thinkingTail.isEmpty()) {
                emit.accept(StreamResponse.of(ResponseType.THINKING, thinkingTail, false), result.content);
            }
            if (answerTail != null && !answerTail.isEmpty()) {
                emit.accept(StreamResponse.of(ResponseType.ANSWER, answerTail, false), result.content);
            }
        }
        // 有些 provider 分片流工具参数、末块给整装调用——组装后再解码一次，
        // 跨 provider 分片的句柄就不会漏进工具执行。
        if (result.toolCalls != null) {
            runtime.decodeToolCalls(result.toolCalls);
            for (ToolCall toolCall : result.toolCalls) {
                if (toolCall.getUnresolvedHandles() == null || toolCall.getUnresolvedHandles().isEmpty()) {
                    continue;
                }
                log.warn("[Agent][Stream] Tool {} ({}) contains unresolvable model handle(s): {}",
                        toolCall.getFunction().getName(), toolCall.getId(), toolCall.getUnresolvedHandles());
            }
        }
        List<String> orphans = runtime.orphanResourceHandles(result.content);
        if (orphans != null && !orphans.isEmpty()) {
            log.warn("[Agent][Stream] Model emitted {} unresolvable resource handle(s): {}",
                    orphans.size(), orphans);
        }

        // 看门狗取消的是 provider 上下文，流只会冒出泛化取消——改述成停顿。
        if (stalled.get()) {
            // 时长用标准 ISO-8601 形态（Duration.toString）
            result.streamError = "LLM stream stalled: no output for " + stallTimeout;
        }

        log.info("[Agent][Stream] Completed: chunks={}, content_len={}, tool_calls={}, type_distribution={}",
                chunkCount[0], result.content.length(),
                result.toolCalls == null ? 0 : result.toolCalls.size(), responseTypeCounts);

        if (result.streamError != null && !result.streamError.isEmpty()) {
            throw new AgentEngineException("LLM stream error: " + result.streamError);
        }
        return result;
    }

    /** 建立模型流；用户停止打断发送时返回 null（取消，不是失败）。 */
    private static ChatStream openStreamOrNull(Runtime runtime, List<ChatMessage> encoded,
            ChatOptions opts) {
        try {
            return runtime.openStream(encoded, opts);
        } catch (RuntimeException e) {
            // 用户停止会打断发送中的 HTTP 请求（模型层映射为 request-interrupted）。
            if (runtime.cancellation() != null) {
                log.info("[Agent][Stream] canceled while opening model stream");
                return null;
            }
            log.error("[Agent][Stream] Failed to start LLM stream", e);
            throw new AgentEngineException(e.getMessage() == null ? e.toString() : e.getMessage(), e);
        }
    }

    /** 取下一片；停止打断等待时返回 null（已累计内容按取消收束）。 */
    private static StreamResponse nextChunk(ChatStream stream, Duration stallTimeout,
            AtomicLong lastChunkAt, AtomicBoolean stalled, Runtime runtime) {
        try {
            return pollChunk(stream, stallTimeout, lastChunkAt, stalled);
        } catch (AgentEngineException e) {
            if (runtime.cancellation() != null) {
                log.info("[Agent][Stream] canceled while waiting for chunk");
                return null;
            }
            throw e;
        }
    }

    /**
     * 停顿看门狗语义：超过 stallTimeout 无输出 → 置位 stalled
     * 并结束消费。刻意不限制总时长：流大参数的轮次会连续产出走很久。
     */
    private static StreamResponse pollChunk(ChatStream stream,
            Duration stallTimeout, AtomicLong lastChunkAt, AtomicBoolean stalled) {
        while (true) {
            long idle = System.nanoTime() - lastChunkAt.get();
            long remaining = stallTimeout.toNanos() - idle;
            StreamResponse chunk;
            try {
                if (remaining <= 0) {
                    chunk = stream.poll();
                } else {
                    // 在窗口内密探（stallTimeout/4），检出的间隙贴近配置值。
                    chunk = stream.poll(Math.min(remaining, stallTimeout.toNanos() / 4),
                            TimeUnit.NANOSECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                // 中断同样属于"提前离开"，关流让上游 provider 调用终止。
                stream.close();
                throw new AgentEngineException("context canceled");
            }
            if (chunk == null) {
                if (System.nanoTime() - lastChunkAt.get() >= stallTimeout.toNanos()) {
                    log.error("[Agent][Stream] No output for {} (stall timeout {}); cancelling LLM stream",
                            Duration.ofNanos(System.nanoTime() - lastChunkAt.get()), stallTimeout);
                    stalled.set(true);
                    return null;
                }
                continue;
            }
            return chunk;
        }
    }
}
