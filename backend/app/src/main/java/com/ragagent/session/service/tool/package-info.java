/**
 * agent 工具族后端：按族拆分的 seam 桥接与工具构造（KB 检索 / wiki / data_* / web）。
 *
 * <p>入口 {@link com.ragagent.session.service.tool.AgentToolBackends}：allowedTools
 * 分发与工具族组合；各族实现见 {@code AgentToolKbBackends} / {@code AgentToolWikiBackends} /
 * {@code AgentToolDataBackends} / {@code AgentToolWebBackends}。</p>
 *
 * <p>依赖 knowledge.api / retrieval.api / memory.api / websearch.api / agenttools。</p>
 */
package com.ragagent.session.service.tool;
