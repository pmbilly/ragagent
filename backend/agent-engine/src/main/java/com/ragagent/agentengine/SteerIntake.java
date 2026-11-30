package com.ragagent.agentengine;

import com.ragagent.agentengine.api.SteerMessage;
import com.ragagent.agentengine.api.SteerSink;
import com.ragagent.agentengine.api.UserMessageInjectedData;
import com.ragagent.agentengine.domain.AgentState;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.eventbus.EventIds;
import com.ragagent.modelruntime.api.ChatMessage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 引擎侧 steer（运行中注入）消费协作者：注入内容净化与轮首/收束前 drain。
 *
 * <p>可窄装配的协作者：只持有 {@link EventBusInterface}；sink 由调用方在
 * <b>每次 drain 时显式传入</b>——{@code AgentEngine.setSteerSink} 的晚绑定语义
 * 由这一参数化保持（换 sink/清空即时生效，不固化构造时状态）。事件发布用
 * 自己的 {@code eventBus}（引擎构造期已把 null 归一为实际总线）。</p>
 */
final class SteerIntake {

    private static final Logger log = LoggerFactory.getLogger(SteerIntake.class);

    private final EventBusInterface eventBus;

    SteerIntake(EventBusInterface eventBus) {
        this.eventBus = eventBus;
    }

    /** 换行归一 + trim，与 chat pipeline 对 user query 的处理一致。 */
    static String sanitizeSteerContent(String content) {
        return content.replace("\r\n", "\n").replace("\r", "\n").trim();
    }

    /**
     * 轮边界 drain steer：压缩后、下一次 LLM 调用前，注入文本
     * 落在保护尾内、计入 engine.budget.recordSentCount 的增量、下一次调用立即可见。
     * 持久化先于追加：失败留下事件待下次重试——先追加会让模型看到历史没记录的文本。
     *
     * @return 注入条数
     */
    int drainSteerMessages(SteerSink steerSink, AgentState state, AgentEngine.MsgRef messagesRef,
            String sessionId, String messageId) {
        if (steerSink == null) {
            return 0;
        }
        List<SteerMessage> events;
        try {
            events = steerSink.pollSteer(sessionId, messageId, 0);
        } catch (RuntimeException e) {
            log.warn("[Agent] Steer poll failed at round {}", state.getCurrentRound() + 1, e);
            return 0;
        }
        if (events == null || events.isEmpty()) {
            return 0;
        }

        int injected = 0;
        for (SteerMessage evt : events) {
            String content = sanitizeSteerContent(evt.content());
            if (content.isEmpty()) {
                continue;
            }
            String steerId = evt.id() == null ? "" : evt.id();
            String userMessageId = steerSink.persistSteerMessage(sessionId, messageId,
                    new SteerMessage(steerId, content, evt.mentionedItems(), evt.channel()));
            if (userMessageId == null || userMessageId.isEmpty()) {
                log.warn("[Agent] Steer persist failed for {}, leaving event pending", steerId);
                continue;
            }
            messagesRef.items.add(new ChatMessage("user", steerMessageContent(content)));
            if (state.getPendingSteerMessages() == null) {
                state.setPendingSteerMessages(new ArrayList<>());
            }
            state.getPendingSteerMessages().add(userMessageId);
            eventBus.emit(new Event(EventIds.generateEventId("injected"),
                    EventType.EVENT_USER_MESSAGE_INJECTED, sessionId,
                    new UserMessageInjectedData(steerId, content, messageId, userMessageId), null, ""));
            injected++;
        }
        if (injected > 0) {
            log.info("[Agent][Round-{}] Injected {} steered user message(s) into the turn",
                    state.getCurrentRound() + 1, injected);
        }
        return injected;
    }

    /** 只给模型输入加投递上下文；持久化行与 UI 保留原文。 */
    static String steerMessageContent(String content) {
        return "<steerMessage>\n" + content + "\n</steerMessage>\n<continueTask>\n"
                + "This is guidance for the task in progress. Apply it and continue unfinished work "
                + "unless the user explicitly changes or cancels the task.\n</continueTask>";
    }

    /** JSON-decoded map 读字符串；缺键/非字符串返回空串。 */
    static String mapString(Map<String, Object> m, String key) {
        if (m == null) {
            return "";
        }
        Object v = m.get(key);
        return v instanceof String s ? s : "";
    }
}
