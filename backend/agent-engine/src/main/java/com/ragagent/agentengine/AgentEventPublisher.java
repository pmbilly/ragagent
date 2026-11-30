package com.ragagent.agentengine;

import com.ragagent.agentengine.api.ErrorData;
import com.ragagent.agentengine.domain.AgentState;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.eventbus.EventIds;
import java.time.Instant;
import java.util.function.Function;

/** 失败事件与终态帧的唯一发布者：错误帧在前、终态帧恰好一次。 */
final class AgentEventPublisher {

    /** 终态帧出口（FinalizePhase）；errorText 为 null 表示成功收尾。 */
    interface CompletionSink {
        void emit(AgentState state, String sessionId, String messageId,
                  Instant startTime, String errorText);
    }

    private final EventBusInterface eventBus;
    private final Function<Throwable, String> wireText;
    private final CompletionSink completion;

    AgentEventPublisher(EventBusInterface eventBus, Function<Throwable, String> wireText,
                        CompletionSink completion) {
        this.eventBus = eventBus;
        this.wireText = wireText;
        this.completion = completion;
    }

    /** 失败时先发错误事件（终态帧由调用方随后补）。 */
    void emitError(String sessionId, String errorText) {
        eventBus.emit(new Event(EventIds.generateEventId("error"), EventType.EVENT_ERROR,
                sessionId, new ErrorData(errorText, "", "agent_execution", sessionId,
                        "", null), null, ""));
    }

    /** 终态门：并发/失败/成功路径共用，恰好一次。 */
    boolean tryEmitCompletion(AgentRunContext ctx, String errorText) {
        if (!ctx.completionEmitted.compareAndSet(false, true)) {
            return false;
        }
        completion.emit(ctx.state, ctx.sessionId, ctx.messageId, ctx.startTime, errorText);
        return true;
    }
}
