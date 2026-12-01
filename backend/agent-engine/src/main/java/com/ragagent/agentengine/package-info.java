/**
 * Agent 引擎模块入口（根包）只保留 {@code AgentEngineFactoryImpl} 装配入口。
 *
 * <p>实现按职责分布：{@code react}（主循环、Think/Act/Observe/Finalize、流泵、运行状态）、
 * {@code context}（runtime_context/历史脱敏纯装配）、{@code prompt}（提示词模板与段落）、
 * {@code skill}（技能装载/披露）、{@code tool}（工具框架）、{@code budget}（token 预算）、
 * {@code compaction}（上下文压缩）、{@code consts}（运行常量）、{@code api}/{@code spi}
 * （对外契约与反向端口）、{@code json}。</p>
 *
 * <p>一轮时序：压缩上下文 → 注入 steer → 调模型（{@code ThinkPhase}）→ 终态裁决
 * （{@code ObservePhase}）→ 工具执行（{@code ActPhase}）→ 回灌结果；循环驱动
 * {@code AgentEngine.executeLoop}，单轮编排 {@code ReActIteration}，兜底 {@code FinalizePhase}。</p>
 */
package com.ragagent.agentengine;
