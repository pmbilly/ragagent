package com.ragagent.memory.support;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import java.io.IOException;

/**
 * 记忆域外部十进制字符串 ID → 内部 {@link Long}（JSON 边界的反向解析）。
 *
 * <p>空串/空白/null 归为 {@code null}，与序列化侧的空串语义对称。</p>
 */
public final class MemoryLongIdDeserializer extends JsonDeserializer<Long> {

    @Override
    public Long deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
        JsonToken token = p.currentToken();
        if (token == JsonToken.VALUE_NUMBER_INT) {
            return p.getLongValue();
        }
        String raw = p.getValueAsString();
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return (Long) ctxt.handleWeirdStringValue(Long.class, raw, "invalid decimal id");
        }
    }
}
