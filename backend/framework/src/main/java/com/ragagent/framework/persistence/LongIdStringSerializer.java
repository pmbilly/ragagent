package com.ragagent.framework.persistence;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;

/**
 * bigint 对象 ID 的 JSON 边界序列化：{@link Long} → 十进制字符串，{@code null} 保持 null。
 *
 * <p>为什么不能依赖全局 Jackson：计数/大小/配额等 long 字段必须保持 JSON number；
 * 只有对象主键/引用列才需要字符串（避免前端 2^53 精度丢失）。</p>
 */
public final class LongIdStringSerializer extends JsonSerializer<Long> {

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
