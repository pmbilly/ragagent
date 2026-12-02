package com.ragagent.channel.domain;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;

/**
 * 渠道域 bigint ID 的 JSON 边界序列化：内部 {@link Long} → 外部十进制字符串。
 *
 * <p>可选 ID 保持 {@code null → null}；必填 ID 不会为空。禁止全局 Long→String，
 * 只挂在本域需要保持字符串契约的字段上。</p>
 */
public final class ChannelIdStringSerializer extends JsonSerializer<Long> {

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
