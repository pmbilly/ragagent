package com.ragagent.knowledge.wiki.domain;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;

/**
 * wiki 实体 ID 的 JSON 出口：bigint 内部用 Long，但 HTTP 契约仍是字符串。
 *
 * <p>历史契约里根哨兵是空串（{@code parent_id/folder_id = ""}），迁移到 bigint 后
 * 用 0 表示同一语义，因此 0/null 都输出 {@code ""}；其余输出十进制字符串。</p>
 */
public final class WikiIdStringSerializer extends JsonSerializer<Long> {

    @Override
    public void serialize(Long value, JsonGenerator gen, SerializerProvider serializers)
            throws IOException {
        if (value == null || value == 0L) {
            gen.writeString("");
        } else {
            gen.writeString(Long.toString(value));
        }
    }
}
