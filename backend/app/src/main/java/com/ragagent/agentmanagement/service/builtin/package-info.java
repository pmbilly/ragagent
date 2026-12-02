/**
 * 内置智能体面：{@code BuiltinAgentRegistry}——内置智能体定义、类型与提示词的注册表。
 *
 * <p><b>边界依据</b>：它被用例层、控制器与 channel 的嵌入/IM 子域、
 * {@code agent.prompt} 读取，对 {@code agentmanagement.service} **零反向边**
 * ⇒ 单向边 {@code service → service.builtin}。</p>
 */
package com.ragagent.agentmanagement.service.builtin;
