package com.ragagent.agentengine.spi;

import com.ragagent.agentengine.api.ToolCallTarget;

import com.ragagent.modelruntime.api.ChatMessage;
import java.util.List;

/**
 * MCP 工具会话（引擎侧接口）：单个工具注册表上的目录发布与目标解析。
 *
 * <p>引擎只声明"MCP 需要做什么"，实现放在 MCP 适配层（那里才允许依赖
 * {@code com.ragagent.mcp.*} 与审批栈）。这样 agent 引擎对业务域的 import 归零，
 * 成为可独立成模块的纯引擎域。</p>
 *
 * <p>方向：{@code agent} 定义 + 持有引用；MCP 适配层实现；装配期由 session 注入
 * （见 {@code AgentEngineAssembler}）。</p>
 *
 * <p>载荷按契约惯例用**不透明 JSON**（{@code Object}）：本接口不引 Jackson，
 * 由实现侧按其 JSON 库解释。</p>
 */
public interface McpToolSession {

    /**
     * 启动期准备：按需广告来源，随后加载完整函数定义。
     *
     * @param direct 完整暴露的兼容路径（true = 不做 describe 才发布的限制）
     */
    void prepare(boolean direct);

    /** 在模型请求之间发布就绪定义（不做网络发现）；只在并行工具执行空闲时调用。 */
    void refresh();

    /** 把本会话已 describe / 调用过的工具重新发布，新引擎无需再 describe 一轮。 */
    void rememberHistory(List<ChatMessage> messages);

    /**
     * 展示层的调用目标解析（原始调用名、参数、provider 元数据保持可回放）。
     *
     * @return null = 不是 MCP 代理调用 / 展示层不得提前鉴权
     */
    ToolCallTarget callTarget(String name, Object raw);

    /** 目录是否已 Prepare 过。 */
    boolean isPrepared();

    /** 完整暴露是否开启。 */
    boolean isDirect();

    /** 目录里是否存在该服务（提示词绑定显式服务提及用）。 */
    boolean hasServer(String serviceId);
}
