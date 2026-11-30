package com.ragagent.agentengine;

import com.ragagent.agentengine.budget.TokenEstimator;
import com.ragagent.agentengine.compaction.CompactionSettings;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ToolDefinitions;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 工具结果窗口兜底裁剪：把超预算的工具输出换成预览/标记，直到装进上下文窗口。
 */
final class ToolResultTrimmer {

    private static final Logger log = LoggerFactory.getLogger(ToolResultTrimmer.class);

    private ToolResultTrimmer() {
    }

    private static final int MIN_TOOL_RESULT_TOKENS = 8 * 1024;
    private static final int MAX_TOOL_RESULT_TOKENS = 32 * 1024;
    private static final int TOOL_RESULT_TOKEN_FRACTION = 5; // 20%
    static final int MIN_FREED_FRACTION = 20; // 5%

/** 用预览替换工具输出直到装进窗口的一部分（最后的兜底）。 */
static AgentEngine.WindowOutcome trim(List<ChatMessage> messages, int round,
            CompactionSettings settings, TokenEstimator estimator) {
    ContextBudget.TrimOutcome trimmed = ContextBudget.trimToolResultsToBudget(messages, estimator,
            toolResultBudget(settings.maxContextTokens()));
    if (!trimmed.ok()) {
        return new AgentEngine.WindowOutcome(messages, false);
    }
    log.info("[Agent][Round-{}] Trimmed tool results to the token budget", round);
    return new AgentEngine.WindowOutcome(trimmed.messages(), true);
}

static int toolResultBudget(int maxContextTokens) {
    if (maxContextTokens <= 0) {
        return MAX_TOOL_RESULT_TOKENS;
    }
    int budget = maxContextTokens / TOOL_RESULT_TOKEN_FRACTION;
    if (budget < MIN_TOOL_RESULT_TOKENS) {
        return MIN_TOOL_RESULT_TOKENS;
    }
    if (budget > MAX_TOOL_RESULT_TOKENS) {
        return MAX_TOOL_RESULT_TOKENS;
    }
    return budget;
}

/** trimToolResultsToBudget 的 (messages, ok)。 */

static ChatMessage shallowCopy(ChatMessage m) {
    ChatMessage c = new ChatMessage(m.getRole(), m.getContent());
    c.setMultiContent(m.getMultiContent());
    c.setName(m.getName());
    c.setToolCallId(m.getToolCallId());
    c.setToolCalls(m.getToolCalls());
    c.setImages(m.getImages());
    c.setReasoningContent(m.getReasoningContent());
    c.setKind(m.getKind());
    return c;
}

static String compactedToolResultMarker(String content) {
    return "[Tool result compacted: original_bytes=" + content.length()
            + ". Re-run the tool with narrower filters or a smaller range if more detail is needed.]";
}

/** 单条工具消息压到 maxTokens 内（keep 值二分）。 */
static ChatMessage compactToolMessage(ChatMessage msg, int maxTokens,
        TokenEstimator estimator) {
    String content = msg.getContent();
    int runeCount = content.codePointCount(0, content.length());
    ChatMessage base = shallowCopy(msg);
    base.setContent(compactedToolResultMarker(content));
    if (ToolDefinitions.TOOL_DISCOVER_MCP_TOOLS.equals(msg.getName())) {
        // 目录游标与参数 schema 是结构化协议数据；头尾预览会静默删掉必填字段或约束。
        base.setContent("[MCP directory result omitted to fit the context budget. Use smaller list pages. If "
                + "a single describe result cannot fit, report that limitation; do not invoke a tool "
                + "using a partial schema.]");
        return base;
    }
    if (runeCount == 0 || estimator.estimateMessage(base) >= maxTokens) {
        return base;
    }

    ChatMessage best = base;
    int low = 1;
    int high = runeCount;
    while (low <= high) {
        int keep = low + (high - low) / 2;
        int head = keep / 4;
        int tail = keep - head;
        int headEnd = content.offsetByCodePoints(0, head);
        int tailStart = content.offsetByCodePoints(content.length(), -tail);
        ChatMessage candidate = shallowCopy(base);
        candidate.setContent(base.getContent() + "\n\n" + content.substring(0, headEnd)
                + "\n...[tool result preview omitted]...\n" + content.substring(tailStart));
        if (estimator.estimateMessage(candidate) <= maxTokens) {
            best = candidate;
            low = keep + 1;
        } else {
            high = keep - 1;
        }
    }
    return best;
}

/** 响应分析的裁决。 */

}
