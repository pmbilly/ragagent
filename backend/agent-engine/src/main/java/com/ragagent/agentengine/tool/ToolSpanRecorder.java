package com.ragagent.agentengine.tool;

import static com.ragagent.agentengine.tool.ToolCallFormatting.*;

import com.ragagent.agentengine.api.AgentToolCall;
import com.ragagent.agentengine.api.ToolCallTarget;
import com.ragagent.framework.tracing.langfuse.LangfuseManager;
import com.ragagent.framework.tracing.langfuse.Span;
import com.ragagent.modelruntime.api.ToolCall;
import java.util.LinkedHashMap;
import java.util.Map;

/** 工具调用的 Langfuse span 生命周期：输入键脱敏、meta 装配与结果分类收尾。 */
public final class ToolSpanRecorder {

    private static final int LANGFUSE_TOOL_OUTPUT_PREVIEW = 4000;

    private ToolSpanRecorder() {
    }

    /** 一次工具 span 的输入上下文（index 为 1 基展示序号）。 */
    public record Context(ToolCall tc, int toolIndex, int iteration, int round, String sessionId,
            String executionName, Map<String, Object> executionArgs, ToolCallTarget target) {
    }

    public static Span start(Context call) {
        ToolCall tc = call.tc();
        // database_query 的 SQL 被提示层判敏感；langfuse 同策略：原始参数只报键。
        Map<String, Object> toolSpanInput = buildToolSpanInput(tc, call.executionArgs(),
                Boolean.TRUE.equals(TOOL_HINT_SENSITIVE_ARGS.get(call.executionName())));
        if (call.target() != null) {
            toolSpanInput.put("mcp_service", call.target().getServiceName());
            toolSpanInput.put("mcp_tool", call.target().getToolName());
        }
        Object resolutionValue = toolSpanInput.get("argument_resolution");
        String argumentResolution = resolutionValue instanceof String s ? s : "";
        Map<String, Object> toolSpanMeta = new LinkedHashMap<>();
        toolSpanMeta.put("iteration", call.iteration());
        toolSpanMeta.put("round", call.round());
        toolSpanMeta.put("tool_index", call.toolIndex());
        toolSpanMeta.put("toolCallId", tc.getId());
        toolSpanMeta.put("sessionId", call.sessionId());
        toolSpanMeta.put("argument_resolution", argumentResolution);
        toolSpanMeta.put("unresolved_handle_count",
                tc.getUnresolvedHandles() == null ? 0 : tc.getUnresolvedHandles().size());
        return LangfuseManager.get().startSpan(new LangfuseManager.SpanOptions(
                "agent.tool." + call.executionName(), toolSpanInput, toolSpanMeta));
    }

    /** 收尾：结果分类（异常恒错误；success=false 也记错误，LLM 会换思路重试）。 */
    public static void finish(Span span, AgentToolCall tc, RuntimeException execErr, long durationMs) {
        if (span == null) {
            return;
        }
        boolean success = tc.getResult() != null && tc.getResult().isSuccess();
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("success", success);
        output.put("durationMs", durationMs);
        if (tc.getResult() != null) {
            if (!tc.getResult().getOutput().isEmpty()) {
                output.put("output", ToolCallFormatting.truncateRunes(
                        tc.getResult().getOutput(), LANGFUSE_TOOL_OUTPUT_PREVIEW));
                output.put("output_len", tc.getResult().getOutput().length());
            }
            if (!tc.getResult().getError().isEmpty()) {
                output.put("error", tc.getResult().getError());
            }
            if (tc.getResult().getData() != null && !tc.getResult().getData().isEmpty()) {
                // Data 结构化但可以任意大——只报键形状。
                output.put("data_keys", sortedKeys(tc.getResult().getData()));
            }
            if (tc.getResult().getImages() != null && !tc.getResult().getImages().isEmpty()) {
                output.put("image_count", tc.getResult().getImages().size());
            }
        }
        // span 结果分类：execErr 恒错误；Success=false 的结果也当错误（LLM 会换个思路重试）。
        String spanErr = null;
        if (execErr != null) {
            spanErr = execErr.getMessage();
        } else if (tc.getResult() != null && !tc.getResult().isSuccess()) {
            String msg = tc.getResult().getError();
            if (msg == null || msg.isEmpty()) {
                msg = "tool returned success=false";
            }
            spanErr = msg;
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("success", success);
        meta.put("durationMs", durationMs);
        span.finish(output, meta, spanErr);
    }
}
