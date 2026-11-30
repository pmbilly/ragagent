package com.ragagent.modelruntime.adapter.provider.chat.anthropic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.stream.ResponseType;
import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.modelruntime.adapter.provider.chat.common.SseReader;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.StreamResponse;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;

/**
 * Anthropic SSE 读取：事件解码、工具输入增量、用量合并与终态帧。
 */
final class AnthropicStreamReader {

    private static final ObjectMapper MAPPER =
            JsonMappers.lenient();

    private AnthropicStreamReader() {
    }

    /**
     * 非流式入口拿到 {@code text/event-stream} 时的整段解析。
     * 与流式路径共用 {@link AnthropicToolStream}，但总量按 {@code max()} 逐次合并。
     */
    static ChatResponse parseSse(InputStream reader) {
        SseReader sseReader = new SseReader(reader);
        List<String> contentParts = new ArrayList<>();
        AnthropicToolStream toolStream = new AnthropicToolStream();
        String finishReason = "";
        int inputTokens = 0;
        int outputTokens = 0;
        int cacheReadTokens = 0;
        int cacheWriteTokens = 0;
        boolean cacheReported = false;

        while (true) {
            Optional<SseReader.SseEvent> next;
            try {
                next = sseReader.readEvent();
            } catch (IOException e) {
                throw new IllegalStateException("read SSE response: " + e.getMessage(), e);
            }
            if (next.isEmpty()) {
                break;
            }
            SseReader.SseEvent event = next.get();
            if (event.done()) {
                break;
            }
            if (event.data() == null || event.data().length == 0) {
                continue;
            }

            AnthropicStreamEvent streamEvent = decodeEvent(event);
            if (streamEvent.getError() != null && streamEvent.getError().getMessage() != null
                    && !streamEvent.getError().getMessage().isEmpty()) {
                throw new IllegalStateException("API stream error: " + streamEvent.getError().getMessage());
            }
            toolStream.consume(streamEvent);

            if (streamEvent.getMessage() != null && streamEvent.getMessage().getUsage() != null) {
                AnthropicResponse.Usage u = streamEvent.getMessage().getUsage();
                inputTokens = Math.max(inputTokens, u.getInputTokens());
                outputTokens = Math.max(outputTokens, u.getOutputTokens());
                AnthropicUsage.CacheCounters merged = AnthropicUsage.mergeCacheCounters(cacheReadTokens, cacheWriteTokens,
                        cacheReported, u.getCacheReadInputTokens(), u.getCacheCreationInputTokens());
                cacheReadTokens = merged.read();
                cacheWriteTokens = merged.write();
                cacheReported = merged.reported();
            }
            if (streamEvent.getDelta() != null) {
                if (AnthropicStreamEvent.DELTA_TEXT.equals(streamEvent.getDelta().getType())
                        && streamEvent.getDelta().getText() != null && !streamEvent.getDelta().getText().isEmpty()) {
                    contentParts.add(streamEvent.getDelta().getText());
                }
                if (streamEvent.getDelta().getStopReason() != null
                        && !streamEvent.getDelta().getStopReason().isEmpty()) {
                    finishReason = streamEvent.getDelta().getStopReason();
                }
            }
            if (streamEvent.getUsage() != null) {
                AnthropicResponse.Usage u = streamEvent.getUsage();
                inputTokens = Math.max(inputTokens, u.getInputTokens());
                outputTokens = Math.max(outputTokens, u.getOutputTokens());
                AnthropicUsage.CacheCounters merged = AnthropicUsage.mergeCacheCounters(cacheReadTokens, cacheWriteTokens,
                        cacheReported, u.getCacheReadInputTokens(), u.getCacheCreationInputTokens());
                cacheReadTokens = merged.read();
                cacheWriteTokens = merged.write();
                cacheReported = merged.reported();
            }
        }

        int promptTokens = inputTokens + cacheReadTokens + cacheWriteTokens;
        TokenUsage usage = new TokenUsage();
        usage.setPromptTokens(promptTokens);
        usage.setCompletionTokens(outputTokens);
        usage.setTotalTokens(promptTokens + outputTokens);
        usage.setPromptCacheUsage(cacheReadTokens, cacheWriteTokens,
                Math.max(0, promptTokens - cacheReadTokens), cacheReported);

        ChatResponse result = new ChatResponse();
        result.setContent(String.join("", contentParts));
        result.setFinishReason(toolStream.finishReason(finishReason));
        result.setToolCalls(toolStream.calls());
        result.setUsage(usage);
        return result;
    }

    /**
     * 逐事件转发到队列，末尾一定补一个 done=true 的终态块
     * （出错时改写成 ERROR + finish_reason="incomplete"，用量与工具调用照带）。
     */
    static void process(InputStream body, String model, BlockingQueue<StreamResponse> streamQueue) {
        SseReader sseReader = new SseReader(body);
        TokenUsage usage = null;
        String finishReason = "";
        AnthropicToolStream toolStream = new AnthropicToolStream();

        while (true) {
            Optional<SseReader.SseEvent> next;
            try {
                next = sseReader.readEvent();
            } catch (IOException e) {
                finish(streamQueue, model, usage, toolStream, finishReason,
                        new IllegalStateException("read SSE response: " + e.getMessage(), e));
                return;
            }
            if (next.isEmpty()) {
                finish(streamQueue, model, usage, toolStream, finishReason, null);
                return;
            }
            SseReader.SseEvent event = next.get();
            if (event.done()) {
                finish(streamQueue, model, usage, toolStream, finishReason, null);
                return;
            }
            if (event.data() == null || event.data().length == 0) {
                continue;
            }

            AnthropicStreamEvent streamEvent;
            try {
                streamEvent = decodeEvent(event);
            } catch (RuntimeException e) {
                finish(streamQueue, model, usage, toolStream, finishReason, e);
                return;
            }
            if (streamEvent.getError() != null && streamEvent.getError().getMessage() != null
                    && !streamEvent.getError().getMessage().isEmpty()) {
                finish(streamQueue, model, usage, toolStream, finishReason,
                        new IllegalStateException("API stream error: " + streamEvent.getError().getMessage()));
                return;
            }
            toolStream.consume(streamEvent);

            if (AnthropicStreamEvent.TYPE_CONTENT_BLOCK_START.equals(streamEvent.getType())
                    && streamEvent.getContentBlock() != null
                    && AnthropicContentBlock.TYPE_TOOL_USE.equals(streamEvent.getContentBlock().getType())) {
                AnthropicContentBlock block = streamEvent.getContentBlock();
                StreamResponse chunk = StreamResponse.of(ResponseType.TOOL_CALL, "", false);
                // data 是 map 时按键字母序序列化，故这里用有序 map 且按序插入
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("toolCallId", nullSafe(block.getId()));
                data.put("toolName", nullSafe(block.getName()));
                chunk.setData(data);
                if (!put(streamQueue, chunk)) {
                    return;
                }
            }
            if (streamEvent.getMessage() != null && streamEvent.getMessage().getUsage() != null) {
                AnthropicResponse.Usage u = streamEvent.getMessage().getUsage();
                usage = AnthropicUsage.mergeUsage(usage, u.getInputTokens(), u.getOutputTokens(),
                        u.getCacheReadInputTokens(), u.getCacheCreationInputTokens());
            }
            if (streamEvent.getDelta() != null) {
                if (streamEvent.getDelta().getStopReason() != null && !streamEvent.getDelta().getStopReason().isEmpty()) {
                    finishReason = streamEvent.getDelta().getStopReason();
                }
                if (AnthropicStreamEvent.DELTA_TEXT.equals(streamEvent.getDelta().getType())
                        && streamEvent.getDelta().getText() != null && !streamEvent.getDelta().getText().isEmpty()) {
                    if (!put(streamQueue, StreamResponse.of(
                            ResponseType.ANSWER, streamEvent.getDelta().getText(), false))) {
                        return;
                    }
                }
            }
            if (streamEvent.getUsage() != null) {
                AnthropicResponse.Usage u = streamEvent.getUsage();
                usage = AnthropicUsage.mergeUsage(usage, u.getInputTokens(), u.getOutputTokens(),
                        u.getCacheReadInputTokens(), u.getCacheCreationInputTokens());
            }
            if (AnthropicStreamEvent.TYPE_MESSAGE_STOP.equals(streamEvent.getType())) {
                finish(streamQueue, model, usage, toolStream, finishReason, null);
                return;
            }
        }
    }

    /** 补发流末尾的终态块。 */
    private static void finish(BlockingQueue<StreamResponse> streamQueue, String model, TokenUsage usage,
                               AnthropicToolStream toolStream, String finishReason, RuntimeException error) {
        StreamResponse chunk = new StreamResponse();
        chunk.setResponseType(ResponseType.ANSWER);
        chunk.setDone(true);
        chunk.setUsage(usage);
        chunk.setToolCalls(toolStream.calls());
        chunk.setFinishReason(toolStream.finishReason(finishReason));
        if (error != null) {
            chunk.setResponseType(ResponseType.ERROR);
            chunk.setContent(error.getMessage());
            chunk.setFinishReason(StreamResponse.FINISH_REASON_INCOMPLETE);
        }
        AnthropicUsage.log(model, usage);
        put(streamQueue, chunk);
    }


    private static AnthropicStreamEvent decodeEvent(SseReader.SseEvent event) {
        try {
            AnthropicStreamEvent parsed = MAPPER.readValue(event.data(), AnthropicStreamEvent.class);
            return parsed == null ? new AnthropicStreamEvent() : parsed;
        } catch (IOException e) {
            throw new IllegalStateException("decode SSE response: " + e.getMessage(), e);
        }
    }

    /** 可中断的入队。 */
    private static boolean put(BlockingQueue<StreamResponse> queue, StreamResponse chunk) {
        try {
            queue.put(chunk);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    /** 去掉全部尾部斜杠。 */
}
