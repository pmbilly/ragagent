/**
 * Agent 问答（AGENT 模式）簇。
 *
 * <p>门面 {@code SessionAgentQaService} 编排单轮：解析 agent → 模型面 → 历史 → 建引擎 →
 * 记忆/转向接缝 → 查询组装 → 执行。历史、配置与引擎/工具装配分别由
 * {@code AgentHistoryAssembler} / {@code AgentConfigAssembler} / {@code AgentEngineAssembler}
 * 承担；{@code AgentResolver} 负责只带 agentId 的入口补行。</p>
 */
package com.ragagent.session.qa.agent;
