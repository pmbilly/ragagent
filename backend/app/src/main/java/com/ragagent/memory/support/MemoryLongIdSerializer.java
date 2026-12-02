package com.ragagent.memory.support;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;

/**
 * 记忆域 bigint 对象 ID 的 JSON 边界：内部 {@link Long} → 外部十进制字符串。
 *
 * <p>null 输出空串，保持 memory 实体既有的"可选 ID 恒输出空串"契约
 * （{@code sourceSessionId}/{@code replacesId} 等）。</p>
 */
public final class MemoryLongIdSerializer extends JsonSerializer<Long> {

    @Override
    public void serialize(Long value, JsonGenerator gen, SerializerProvider serializers)
            throws IOException {
        gen.writeString(value == null ? "" : Long.toString(value));
    }
}
