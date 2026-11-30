package com.ragagent.agentengine.api;

import com.ragagent.modelruntime.api.ChatMessage;
import java.util.List;

/**
 * 一轮 Agent 执行的入参（会话/消息标识 + 查询文本 + LLM 上下文 + 图片 URL）。
 *
 * <p>参数对象而不是 5 个并列参数：契约句柄的签名稳定，新增可选输入不破坏调用方。</p>
 */
public record AgentTurn(
        String sessionId,
        String messageId,
        String query,
        List<ChatMessage> llmContext,
        List<String> imageUrls) {

    public AgentTurn {
        llmContext = llmContext == null ? List.of() : List.copyOf(llmContext);
        imageUrls = imageUrls == null ? List.of() : List.copyOf(imageUrls);
    }
}
