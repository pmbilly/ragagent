package com.ragagent.datasource.domain.support;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;

/**
 * 数据源域 bigint ID 的 JSON 边界序列化：内部 {@link Long} → 外部十进制字符串。
 *
 * <p>数据源实体/同步日志的既有 JSON 契约里，未赋值的 ID 是空串（不是 {@code null}），
 * 因此这里 {@code null → ""}；其余输出十进制字符串。</p>
 */
public final class DataSourceIdStringSerializer extends JsonSerializer<Long> {

    @Override
    public void serialize(Long value, JsonGenerator gen, SerializerProvider serializers)
            throws IOException {
        gen.writeString(Long.toString(value));
    }
}
