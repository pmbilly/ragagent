package com.ragagent.agentengine.context;

import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ToolDefinitions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 历史检索结果的模型面脱敏：把旧轮 KB 工具结果换成固定提示。
 */
public final class HistoryRetrievalRedactor {

    private HistoryRetrievalRedactor() {
    }

    private static final Map<String, Boolean> KB_TOOL_NAMES = buildKbToolNames();

    private static Map<String, Boolean> buildKbToolNames() {
        Map<String, Boolean> m = new LinkedHashMap<>();
        m.put(ToolDefinitions.TOOL_KNOWLEDGE_SEARCH, true);
        m.put(ToolDefinitions.TOOL_GREP_CHUNKS, true);
        m.put(ToolDefinitions.TOOL_LIST_KNOWLEDGE_CHUNKS, true);
        m.put(ToolDefinitions.TOOL_QUERY_KNOWLEDGE_GRAPH, true);
        m.put(ToolDefinitions.TOOL_GET_DOCUMENT_INFO, true);
        m.put(ToolDefinitions.TOOL_WIKI_SEARCH, true);
        m.put(ToolDefinitions.TOOL_WIKI_READ_PAGE, true);
        m.put(ToolDefinitions.TOOL_WIKI_READ_SOURCE_DOC, true);
        return m;
    }

    /** 历史 KB 工具结果替换成短标记，防 LLM 复用过期检索数据。 */
    public static List<ChatMessage> redactHistoryKBResults(List<ChatMessage> llmContext) {
        List<ChatMessage> redacted = new ArrayList<>(llmContext.size());
        for (ChatMessage msg : llmContext) {
            if ("tool".equals(msg.getRole()) && Boolean.TRUE.equals(KB_TOOL_NAMES.get(msg.getName()))) {
                redacted.add(ChatMessage.tool(msg.getToolCallId(), msg.getName(),
                        "[Previous retrieval result omitted — knowledge base may have changed. Please perform a fresh search.]"));
            } else {
                redacted.add(msg);
            }
        }
        return redacted;
    }

}
