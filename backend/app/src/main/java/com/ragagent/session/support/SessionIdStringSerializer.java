package com.ragagent.session.support;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;

/**
 * 会话域 bigint ID 的 JSON 边界序列化：内部 {@link Long} → 外部十进制字符串。
 *
 * <p>可选 ID（模型/知识条目等）保持 {@code null → null}；必填 ID（会话/消息）不会为空。</p>
 */
public final class SessionIdStringSerializer extends JsonSerializer<Long> {

    @Override
    public void serialize(Long value, JsonGenerator gen, SerializerProvider serializers)
            throws IOException {
        if (value == null) {
            gen.writeNull();
        } else {
            gen.writeString(Long.toString(value));
        }
    }
}
