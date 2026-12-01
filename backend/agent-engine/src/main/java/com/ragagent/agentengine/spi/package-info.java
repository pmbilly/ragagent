/**
 * Agent 引擎反向端口：由 app／外部实现的只读技能目录与 MCP 工具会话。
 *
 * <p>运行期 SPI 不放 API；SteerSink 因 {@code AgentEngineHandle} 公开签名仍需留在 api（见
 * {@code AgentEngineHandle}）。</p>
 */
package com.ragagent.agentengine.spi;
