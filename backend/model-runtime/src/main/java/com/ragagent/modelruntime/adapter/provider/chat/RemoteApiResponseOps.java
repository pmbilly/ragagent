package com.ragagent.modelruntime.adapter.provider.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ModelRuntimeCode;
import com.ragagent.modelruntime.api.ToolCall;
import com.ragagent.modelruntime.domain.ProviderMetadataMaps;
import java.util.ArrayList;
import java.util.List;

/**
 * 响应解析协作者（自 {@link RemoteApiChat} 拆出）：choices[0] 解析、<think> 标签剥离与厂商工具调用元数据回填。
 * 持门面回引用 adapter（可变，测试可替换）与 provider，共享 static {@code RemoteApiLog.textOrEmpty}
 * 经门面类名访问。
 */
final class RemoteApiResponseParser {

    private final RemoteApiClientContext ctx;

    RemoteApiResponseParser(RemoteApiClientContext ctx) {
        this.ctx = ctx;
    }

    // 非流式响应解析

    /** 取 choices[0]，剥 thinking 标签，带出 tool_calls 与 usage。 */
    ChatResponse parseCompletionResponse(JsonNode resp) {
        JsonNode choices = resp == null ? null : resp.get("choices");
        if (choices == null || !choices.isArray() || choices.isEmpty()) {
            throw BizException.of(ModelRuntimeCode.RESPONSE_EMPTY, 500);
        }
        JsonNode choice = choices.get(0);
        JsonNode message = choice.path("message");

        ChatResponse response = new ChatResponse();
        response.setContent(removeThinkingContent(RemoteApiLog.textOrEmpty(message.get("content"))));
        response.setFinishReason(RemoteApiLog.textOrEmpty(choice.get("finish_reason")));
        response.setUsage(PromptCache.tokenUsageFromOpenAI(resp.get("usage"), ctx.provider));

        JsonNode toolCalls = message.get("tool_calls");
        if (toolCalls != null && toolCalls.isArray() && !toolCalls.isEmpty()) {
            List<ToolCall> out = new ArrayList<>(toolCalls.size());
            for (JsonNode tc : toolCalls) {
                ToolCall call = new ToolCall();
                call.setId(RemoteApiLog.textOrEmpty(tc.get("id")));
                call.setType(RemoteApiLog.textOrEmpty(tc.get("type")));
                JsonNode fn = tc.path("function");
                call.getFunction().setName(RemoteApiLog.textOrEmpty(fn.get("name")));
                call.getFunction().setArguments(RemoteApiLog.textOrEmpty(fn.get("arguments")));
                out.add(call);
            }
            response.setToolCalls(out);
        }
        return response;
    }

    /**
     * 用**原始响应体**里的 tool_call 对象抽取
     * 厂商特有状态（Gemini 的 extra_content），按 index 回填。
     */
    void applyCompletionToolCallMetadata(JsonNode body, ChatResponse result) {
        if (result == null || result.getToolCalls() == null || result.getToolCalls().isEmpty()) {
            return;
        }
        JsonNode choices = body == null ? null : body.get("choices");
        if (choices == null || !choices.isArray() || choices.isEmpty()) {
            return;
        }
        JsonNode toolCalls = choices.get(0).path("message").get("tool_calls");
        if (toolCalls == null || !toolCalls.isArray()) {
            return;
        }
        int fallbackIndex = 0;
        for (JsonNode rawToolCall : toolCalls) {
            int idx = rawToolCall.hasNonNull("index") ? rawToolCall.get("index").asInt() : fallbackIndex;
            if (idx >= 0 && idx < result.getToolCalls().size()) {
                result.getToolCalls().get(idx)
                        .setProviderMetadata(ProviderMetadataMaps.toObjectMap(
                                ctx.adapter().extractToolCallMetadata(rawToolCall)));
            }
            fallbackIndex++;
        }
    }

    /**
     * 移除思考模型输出里的 {@code <think>...</think>}。
     * 仅当内容以 {@code <think>} 开头才处理；取**最后一个** {@code </think>}（容忍嵌套）；
     * 找不到闭标签（思考被截断）返回空串。
     */
    static String removeThinkingContent(String content) {
        final String thinkStartTag = "<think>";
        final String thinkEndTag = "</think>";
        if (content == null) {
            return "";
        }
        String trimmed = content.trim();
        if (!trimmed.startsWith(thinkStartTag)) {
            return content;
        }
        int lastEndIdx = trimmed.lastIndexOf(thinkEndTag);
        if (lastEndIdx != -1) {
            String result = trimmed.substring(lastEndIdx + thinkEndTag.length()).trim();
            return result.isEmpty() ? "" : result;
        }
        return "";
    }

}
