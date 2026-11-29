/**
 * 智能体配置面（从 {@code agentmanagement.service} 切出）：
 * 占位符（{@code AgentPlaceholders}）、类型预设（{@code AgentTypePresets}）。
 *
 * <p><b>边界</b>：agent config jsonb 的契约语义（补默认/校验）落
 * {@code agentmanagement.api.AgentConfigJson}——那是跨域消费的公开面（会话域按同一套
 * 语义读同一份 jsonb）；本包只留域内消费的模板/预设读写。</p>
 *
 * <p><b>切出依据</b>：两类都是**无状态配置/模板读写**——被用例层（{@code CustomAgentService}）、
 * 控制器读取；它们对 {@code agentmanagement.service} **零反向边**（动前断言 + 编译实测）
 * ⇒ 只有 {@code service → service.config} 单向边，包级 SCC 不扩大。</p>
 *
 * <p><b>为什么 {@code AgentSuggestedQuestions} 没进来</b>：它反向持有 {@code CustomAgentService}
 * （推荐问题的 KB scope 解析要读 agent 定义）⇒ 放本面会造 {@code service ⇄ service.config} 环；
 * 它本质是**用例**（编排核心服务），留 {@code service}。</p>
 */
package com.ragagent.agentmanagement.service.config;
