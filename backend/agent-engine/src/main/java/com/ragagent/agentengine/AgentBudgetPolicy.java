package com.ragagent.agentengine;

import com.ragagent.agentengine.api.AgentBudgets;
import com.ragagent.agentengine.api.AgentRunSpec;
import com.ragagent.agentengine.budget.TokenEstimator;
import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.modelruntime.api.ChatMessage;
import java.time.Duration;
import java.util.List;

/**
 * 一轮运行的 token 预算策略：迭代上限、补全预算、上下文预留与裁剪窗口，
 * 以及最近一次调用的 usage 基线。
 *
 * <p>估算器与 baseline 在此内聚；各段协作者只读本类，不各自保存计数。</p>
 */
final class AgentBudgetPolicy {

    private final AgentRunSpec config;
    private final TokenEstimator estimator = new TokenEstimator();

    /** 最近一次 LLM 调用的用量（usage 基线）。 */
    private TokenUsage lastUsage = new TokenUsage();

    /** 最近一次 LLM 调用发送的消息数。 */
    private int lastSentMsgCount;

    AgentBudgetPolicy(AgentRunSpec config) {
        this.config = config;
    }

    TokenEstimator estimator() {
        return estimator;
    }

    TokenUsage lastUsage() {
        return lastUsage;
    }

    int lastSentMsgCount() {
        return lastSentMsgCount;
    }

    void recordUsage(TokenUsage usage) {
        this.lastUsage = usage;
    }

    void recordSentCount(int count) {
        this.lastSentMsgCount = count;
    }

    void resetUsage() {
        this.lastUsage = new TokenUsage();
        this.lastSentMsgCount = 0;
    }

    int estimateCurrentTokens(List<ChatMessage> messages) {
        int baseline = ContextBudget.contextTokensFromUsage(lastUsage);
        if (baseline > 0 && lastSentMsgCount > 0 && lastSentMsgCount <= messages.size()) {
            return baseline + estimator.estimateMessages(messages.subList(deltaStart(messages), messages.size()));
        }
        return estimator.estimateMessages(messages);
    }

    /** 第一个尚未被 lastUsage 覆盖的消息下标。 */
    private int deltaStart(List<ChatMessage> messages) {
        int start = lastSentMsgCount;
        if (start < messages.size() && "assistant".equals(messages.get(start).getRole())) {
            start++;
        }
        return start;
    }

    /** 是否还允许一个 ReAct 轮次；负 MaxIterations = 无上限。 */
    boolean withinIterationBudget(int round) {
        if (config == null) {
            return false;
        }
        if (config.unlimitedIterations()) {
            return true;
        }
        return round < config.getMaxIterations();
    }

    String maxIterationsDisplay() {
        if (config != null && config.unlimitedIterations()) {
            return "unlimited";
        }
        return String.valueOf(config == null ? 0 : config.getMaxIterations());
    }

    /** 单轮 ReAct 的补全预算。 */
    int completionBudget() {
        int configured = 0;
        if (config != null) {
            configured = config.getMaxCompletionTokens();
        }
        return AgentBudgets.agentRoundMaxCompletionTokens(configured);
    }

    int contextReserveTokens() {
        return AgentConsts.contextReserveTokens(completionBudget());
    }

    int clampCompletionBudgetToContext(int currentTokens) {
        int budget = completionBudget();
        if (config == null || config.getMaxContextTokens() <= 0) {
            return budget;
        }
        return AgentConsts.clampCompletionBudgetToContext(config.getMaxContextTokens(), currentTokens, budget);
    }

    Duration llmStallTimeout() {
        return AgentConsts.llmStallTimeout(config == null ? null : config.getLlmCallTimeout());
    }
}
