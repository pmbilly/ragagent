package com.ragagent.session.controller.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ragagent.agentengine.api.MentionedItem;
import java.util.List;

/** steer 队列项：{@code mentionedItems} 仅在事件 data 携带时输出。 */
public record SteerQueueItemVo(
        String steerId,
        String content,
        String delivery,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<MentionedItem> mentionedItems) {
}
