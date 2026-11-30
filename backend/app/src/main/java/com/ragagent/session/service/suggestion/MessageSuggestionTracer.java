package com.ragagent.session.service.suggestion;

import com.ragagent.channel.api.MessageExecutionContext;
import com.ragagent.session.runtime.SessionTrace;
import java.util.LinkedHashMap;
import java.util.Map;

/** 追问建议的观测开启与关联载荷。 */
final class MessageSuggestionTracer {

    private MessageSuggestionTracer() {
    }

    /** 只有抢到生成权的调用方才创建追踪。 */
    static SessionTrace.SpanHandle start(MessageExecutionContext ec, String sessionId,
            String assistantMessageId, Map<String, Object> followUps) {
        SessionTrace.attachTraceparent(ec == null ? null : ec.getLangfuseTraceparent());
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("sessionId", sessionId);
        input.put("assistantMessageId", assistantMessageId);
        input.put("mode", stringValue(followUps, "mode"));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("count", followUps == null ? null : followUps.get("count"));
        metadata.put("modelId", stringValue(followUps, "modelId"));
        metadata.put("sessionId", sessionId);
        metadata.put("messageId", assistantMessageId);
        return SessionTrace.start("follow_up.suggestions", input, metadata);
    }

    private static String stringValue(Map<String, Object> values, String key) {
        if (values == null) {
            return "";
        }
        Object value = values.get(key);
        return value instanceof String text ? text : "";
    }
}
