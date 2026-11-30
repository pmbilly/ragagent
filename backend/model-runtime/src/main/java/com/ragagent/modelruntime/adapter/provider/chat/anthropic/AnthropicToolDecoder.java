package com.ragagent.modelruntime.adapter.provider.chat.anthropic;

import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.FunctionCall;
import com.ragagent.modelruntime.api.ToolCall;
import java.util.ArrayList;
import java.util.List;

/**
 * Anthropic 非流式响应解码：text/tool_use 块与用量。
 */
final class AnthropicToolDecoder {

    private AnthropicToolDecoder() {
    }

    static ChatResponse decodeResponse(AnthropicResponse resp) {
        List<String> parts = new ArrayList<>();
        List<ToolCall> calls = new ArrayList<>();
        if (resp.getContent() != null) {
            for (AnthropicResponse.Block part : resp.getContent()) {
                if (part == null) {
                    continue;
                }
                if (AnthropicContentBlock.TYPE_TOOL_USE.equals(part.getType())) {
                    ToolCall call = new ToolCall();
                    call.setId(part.getId());
                    call.setType("function");
                    call.setFunction(new FunctionCall(part.getName(),
                            part.getInput() == null ? "" : part.getInput().toString()));
                    calls.add(call);
                }
                if (AnthropicContentBlock.TYPE_TEXT.equals(part.getType())
                        && part.getText() != null && !part.getText().isEmpty()) {
                    parts.add(part.getText());
                }
            }
        }

        AnthropicResponse.Usage rawUsage = resp.getUsage();
        int inputTokens = rawUsage == null ? 0 : rawUsage.getInputTokens();
        int outputTokens = rawUsage == null ? 0 : rawUsage.getOutputTokens();
        Integer cacheReadRaw = rawUsage == null ? null : rawUsage.getCacheReadInputTokens();
        Integer cacheWriteRaw = rawUsage == null ? null : rawUsage.getCacheCreationInputTokens();
        int cacheRead = cacheReadRaw == null ? 0 : cacheReadRaw;
        int cacheWrite = cacheWriteRaw == null ? 0 : cacheWriteRaw;
        int promptTokens = inputTokens + cacheRead + cacheWrite;

        TokenUsage usage = new TokenUsage();
        usage.setPromptTokens(promptTokens);
        usage.setCompletionTokens(outputTokens);
        usage.setTotalTokens(promptTokens + outputTokens);
        usage.setPromptCacheUsage(cacheRead, cacheWrite, Math.max(0, promptTokens - cacheRead),
                cacheReadRaw != null || cacheWriteRaw != null);

        ChatResponse result = new ChatResponse();
        result.setContent(String.join("", parts));
        result.setFinishReason(new AnthropicToolStream().finishReason(resp.getStopReason()));
        result.setToolCalls(calls);
        result.setUsage(usage);
        return result;
    }

}
