package com.ragagent.agentengine.api;

/**
 * 一条待注入的 steer 消息（运行中用户插话）。
 *
 * @param id             事件 ID（消费标记按它去重）
 * @param content        原始文本
 * @param mentionedItems 不透明 mentions 载荷（引擎原样透传给持久化实现）
 * @param channel        来源（web/api/im；空按 web）
 */
public record SteerMessage(String id, String content, Object mentionedItems, String channel) {
}
