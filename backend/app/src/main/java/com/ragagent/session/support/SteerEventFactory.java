package com.ragagent.session.support;

import com.ragagent.agentengine.api.MentionedItem;
import com.ragagent.framework.stream.ResponseType;
import com.ragagent.framework.stream.StreamEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * steer 事件载荷组装（StreamEvent.data 是事件协议的动态叶子，Map 形状由协议冻结）。
 *
 * <p>从 {@code SteerController} 移出：控制器只编排 HTTP 语义，事件 data 键序归本工厂。</p>
 */
public final class SteerEventFactory {

    public static final String DELIVERY_INJECT = "inject";

    private SteerEventFactory() {
    }

    /** 构造 steer 事件：data 键序 steerId/channel/delivery/mentionedItems。 */
    public static StreamEvent create(String id, String query, List<MentionedItem> mentionedItems,
                                     String channel, String delivery) {
        StreamEvent evt = new StreamEvent(id, ResponseType.STEER, query, true);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("steerId", id);
        data.put("channel", channel == null ? "" : channel);
        data.put("delivery", delivery == null ? DELIVERY_INJECT : delivery);
        data.put("mentionedItems", mentionedItemsToRaw(mentionedItems));
        evt.setData(data);
        return evt;
    }

    /** 提及项 → 事件 data 的冻结载荷（8 键恒输出）。 */
    static List<MentionedItem.RawPayload> mentionedItemsToRaw(List<MentionedItem> items) {
        List<MentionedItem.RawPayload> out = new ArrayList<>();
        if (items != null) {
            for (MentionedItem item : items) {
                out.add(MentionedItem.RawPayload.of(item));
            }
        }
        return out;
    }
}
