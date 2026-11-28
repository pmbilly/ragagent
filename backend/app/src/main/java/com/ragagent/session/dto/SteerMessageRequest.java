package com.ragagent.session.dto;

import com.ragagent.agentengine.api.MentionedItem;
import java.util.List;

/** {@code POST /sessions/{sessionId}/steer} 的请求体。 */
public record SteerMessageRequest(
        String expectedAssistantMessageId,
        String steerId,
        String query,
        List<MentionedItem> mentionedItems,
        String channel,
        String delivery) {
}
