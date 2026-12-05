package com.ragagent.agentengine.api;

import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.modelruntime.api.LlmChatClient;

/**
 * agent 引擎工厂（装配权下沉到 agent-engine）。
 *
 * <p>装配由 agent-engine 实现侧完成，域侧只准备 {@link AgentEngineRequest}
 * （外部工具 + 本轮输入），不依赖引擎实现类。</p>
 *
 * <p>失败以运行时异常表达；实现唯一（agent-engine 的工厂）。</p>
 */
public interface AgentEngineFactory {

    /** 装配并创建一个引擎实例（每轮对话一个）。 */
    AgentEngineHandle create(AgentEngineRequest request, LlmChatClient chatModel,
                             EventBusInterface eventBus);
}
