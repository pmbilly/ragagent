package com.ragagent.datasource.domain.support;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;

/** 数据源 ID 的 null 出口：既有契约里未赋值的 ID 是空串。 */
public final class DataSourceNullIdStringSerializer extends JsonSerializer<Long> {

    @Override
    public void serialize(Long value, JsonGenerator gen, SerializerProvider serializers)
            throws IOException {
        gen.writeString("");
    }
}
