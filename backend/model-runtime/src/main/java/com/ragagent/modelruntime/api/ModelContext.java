package com.ragagent.modelruntime.api;

import java.util.List;

/** 一次模型请求的上下文边界：句柄编解码、引用协议、工具结果渲染与流式解码。 */
public interface ModelContext {

    String ARGUMENT_RESOLUTION_UNCHANGED = "unchanged";
    String ARGUMENT_RESOLUTION_RESOLVED = "resolved";
    String ARGUMENT_RESOLUTION_PARTIALLY_RESOLVED = "partially_resolved";
    String ARGUMENT_RESOLUTION_UNRESOLVED = "unresolved";

    String protocolPrompt();

    List<ChatMessage> encodeMessages(List<ChatMessage> messages);

    void decodeToolCalls(List<ToolCall> toolCalls);

    void decodeResponse(ChatResponse response);

    ModelContextStream streamDecoder();

    List<String> orphanResourceHandles(String decoded);

    String registerContextChunk(String chunkId, String knowledgeId, String knowledgeBaseId,
            String documentTitle, int chunkIndex, String chunkType);

    String registerDocument(String id);

    String registerKnowledgeBase(String id);

    void registerSearchResults(List<SearchResult> results);

    String compactKnownText(String text);

    String modelToolResult(ToolResult result);

    String modelToolResultForTool(String toolName, ToolResult result);

    String decodeOutputText(String text);

    List<ChatTool> encodeTools(List<ChatTool> tools);
}
