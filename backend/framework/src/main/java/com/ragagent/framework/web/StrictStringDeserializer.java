package com.ragagent.framework.web;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import java.io.IOException;

/**
 * 只接受 JSON 字符串（或 null）的 String 反序列化器。
 *
 * <p>Jackson 默认把数字/布尔强转成字符串，会让 {@code {"name":123}} 静默通过；
 * 对需要严格类型契约的字段用本类标注 {@code @JsonDeserialize}。</p>
 */
public class StrictStringDeserializer extends JsonDeserializer<String> {

    @Override
    public String deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
        if (p.hasToken(JsonToken.VALUE_STRING)) {
            return p.getText();
        }
        if (p.hasToken(JsonToken.VALUE_NULL)) {
            return null;
        }
        return (String) ctxt.handleUnexpectedToken(String.class, p);
    }
}
