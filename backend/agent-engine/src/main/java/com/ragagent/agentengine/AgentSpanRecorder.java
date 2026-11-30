package com.ragagent.agentengine;

import com.ragagent.agentengine.api.AgentRunSpec;
import com.ragagent.agentengine.api.KnowledgeBaseInfo;
import com.ragagent.agentengine.domain.AgentState;
import com.ragagent.framework.tracing.langfuse.LangfuseManager;
import com.ragagent.framework.tracing.langfuse.Span;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 顶层 {@code agent.execute} Langfuse span 的输入/输出装配与收尾。 */
final class AgentSpanRecorder {

    private AgentSpanRecorder() {
    }

    static Span start(AgentRunSpec config, List<KnowledgeBaseInfo> knowledgeBasesInfo,
                      String sessionId, String messageId, String query,
                      int contextMsgs, int imageCount) {
        List<String> kbIds = new ArrayList<>();
        if (knowledgeBasesInfo != null) {
            for (KnowledgeBaseInfo kb : knowledgeBasesInfo) {
                if (kb != null) {
                    kbIds.add(kb.id());
                }
            }
        }
        Map<String, Object> spanInput = new LinkedHashMap<>();
        spanInput.put("query", AgentRunSupport.truncateRunes(query, AgentRunSupport.LANGFUSE_QUERY_PREVIEW));
        spanInput.put("query_len", query.length());
        spanInput.put("context_msgs", contextMsgs);
        spanInput.put("image_count", imageCount);
        Map<String, Object> spanMeta = new LinkedHashMap<>();
        spanMeta.put("sessionId", sessionId);
        spanMeta.put("messageId", messageId);
        spanMeta.put("max_iterations", config.getMaxIterations());
        spanMeta.put("parallel_tool_calls", config.isParallelToolCalls());
        spanMeta.put("web_search", config.isWebSearchEnabled());
        spanMeta.put("multi_turn", config.isMultiTurnEnabled());
        spanMeta.put("knowledge_base_ids", kbIds);
        spanMeta.put("allowed_tools", config.getAllowedTools());
        return LangfuseManager.get().startSpan(
                new LangfuseManager.SpanOptions("agent.execute", spanInput, spanMeta));
    }

    /** 成败共用同一份 span 载荷。 */
    static void finish(Span span, AgentState state, String err) {
        if (span == null) {
            return;
        }
        int totalToolCalls = AgentRunSupport.countTotalToolCalls(state.getRoundSteps());
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("rounds", state.getCurrentRound());
        output.put("steps", state.getRoundSteps().size());
        output.put("toolCalls", totalToolCalls);
        output.put("complete", state.isComplete());
        output.put("final_answer_len", state.getFinalAnswer().length());
        output.put("finalAnswer",
                AgentRunSupport.truncateRunes(state.getFinalAnswer(), AgentRunSupport.LANGFUSE_QUERY_PREVIEW));
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("rounds", state.getCurrentRound());
        meta.put("steps", state.getRoundSteps().size());
        meta.put("toolCalls", totalToolCalls);
        meta.put("complete", state.isComplete());
        span.finish(output, meta, err);
    }
}
