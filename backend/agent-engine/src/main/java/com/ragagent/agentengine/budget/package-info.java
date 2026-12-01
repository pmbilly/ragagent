/**
 * token 预算与上下文占用：{@code TokenEstimator}（估算）、{@code AgentBudgetPolicy}
 * （迭代/补全/预留/usage 基线）、{@code ContextBudget}（工具结果裁剪兜底）、
 * {@code ContextDiagnostics}（占用分解）、{@code ToolResultTrimmer}（预览裁剪）、
 * {@code AgentConsts} 已外迁 {@code consts}。
 */
package com.ragagent.agentengine.budget;
