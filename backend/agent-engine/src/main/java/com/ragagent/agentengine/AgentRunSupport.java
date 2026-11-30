package com.ragagent.agentengine;

import com.ragagent.agentengine.api.AgentStep;
import com.ragagent.modelruntime.api.ChatTool;
import com.ragagent.modelruntime.api.ToolDefinitions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ReAct 运行期的纯函数工具：finish reason 分类、消息/工具计数、码点截断。
 *
 * <p>无状态、不持有引擎；供主循环、各段协作者与 Langfuse span 共用。</p>
 */
final class AgentRunSupport {

    /** agent span 输入里 query/终答的预览上限。 */
    static final int LANGFUSE_QUERY_PREVIEW = 2000;

    private AgentRunSupport() {
    }

    /** 按码点截断 + 尾加 "…"。 */
    static String truncateRunes(String s, int n) {
        if (n <= 0 || s.isEmpty()) {
            return s;
        }
        if (s.codePointCount(0, s.length()) <= n) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, n)) + "…";
    }

    /** 自然停 finish reason。 */
    static boolean isNaturalStopFinishReason(String reason) {
        String r = reason == null ? "" : reason.trim().toLowerCase(Locale.ROOT);
        return switch (r) {
            case "stop", "end_turn", "stop_sequence" -> true;
            default -> false;
        };
    }

    /** 截断 finish reason。 */
    static boolean isLengthFinishReason(String reason) {
        String r = reason == null ? "" : reason.trim().toLowerCase(Locale.ROOT);
        return switch (r) {
            case "length", "max_tokens", "max_output_tokens" -> true;
            default -> false;
        };
    }

    static List<String> listToolNames(List<ChatTool> tools) {
        List<String> names = new ArrayList<>(tools.size());
        for (ChatTool t : tools) {
            names.add(t.getFunction().getName());
        }
        return names;
    }

    static int mcpCatalogDescriptionLen(List<ChatTool> tools) {
        for (ChatTool t : tools) {
            if (ToolDefinitions.TOOL_DISCOVER_MCP_TOOLS.equals(t.getFunction().getName())) {
                return t.getFunction().getDescription().length();
            }
        }
        return 0;
    }

    static int countTotalToolCalls(List<AgentStep> steps) {
        int total = 0;
        if (steps == null) {
            return 0;
        }
        for (AgentStep step : steps) {
            total += step.getToolCalls() == null ? 0 : step.getToolCalls().size();
        }
        return total;
    }
}
