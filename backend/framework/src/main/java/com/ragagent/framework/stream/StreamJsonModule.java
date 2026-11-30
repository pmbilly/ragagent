package com.ragagent.framework.stream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.ragagent.framework.jsonbind.JsonModuleProvider;
import java.io.IOException;

/**
 * 共享流词汇的 Jackson 装配：{@link TokenUsage} 的 snake 键与省略策略、
 * {@link ResponseType}/{@link PromptCacheStatus} 的线上字面量。
 *
 * <p>这些类型已归 framework.stream；序列化规则必须跟包走，否则 framework 自己的
 * 测试与任何不加载 model-runtime JSON 模块的进程都会退回 Jackson 默认形态。</p>
 */
public final class StreamJsonModule extends SimpleModule {

    private static final long serialVersionUID = 1L;

    public StreamJsonModule() {
        super("ragagent-stream-json");
        setMixInAnnotation(TokenUsage.class, TokenUsageMixin.class);
        addSerializer(ResponseType.class, new ResponseTypeSerializer());
        addDeserializer(ResponseType.class, new ResponseTypeDeserializer());
        addSerializer(PromptCacheStatus.class, new PromptCacheStatusSerializer());
        addDeserializer(PromptCacheStatus.class, new PromptCacheStatusDeserializer());
    }

    /** TokenUsage 的 mixin：键名与省略策略逐条对位。 */
    public abstract static class TokenUsageMixin {

        @JsonProperty("prompt_tokens")
        private int promptTokens;

        @JsonProperty("completion_tokens")
        private int completionTokens;

        @JsonProperty("total_tokens")
        private int totalTokens;

        @JsonProperty("cached_tokens")
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        private int cachedTokens;

        @JsonProperty("cache_read_tokens")
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        private int cacheReadTokens;

        @JsonProperty("cache_write_tokens")
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        private int cacheWriteTokens;

        @JsonProperty("cache_miss_tokens")
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        private int cacheMissTokens;

        @JsonProperty("cache_reported")
        private boolean cacheReported;

        @JsonProperty("cache_status")
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        private PromptCacheStatus cacheStatus;
    }

    private static final class ResponseTypeSerializer extends JsonSerializer<ResponseType> {
        @Override
        public void serialize(ResponseType value, JsonGenerator gen, SerializerProvider provider)
                throws IOException {
            gen.writeString(value.value());
        }
    }

    private static final class ResponseTypeDeserializer extends JsonDeserializer<ResponseType> {
        @Override
        public ResponseType deserialize(JsonParser p, DeserializationContext ctxt)
                throws IOException {
            return ResponseType.fromValue(p.getText());
        }
    }

    private static final class PromptCacheStatusSerializer extends JsonSerializer<PromptCacheStatus> {
        @Override
        public void serialize(PromptCacheStatus value, JsonGenerator gen,
                              SerializerProvider provider) throws IOException {
            gen.writeString(value.value());
        }
    }

    private static final class PromptCacheStatusDeserializer extends JsonDeserializer<PromptCacheStatus> {
        @Override
        public PromptCacheStatus deserialize(JsonParser p, DeserializationContext ctxt)
                throws IOException {
            return PromptCacheStatus.fromValue(p.getText());
        }
    }

    /** ServiceLoader 入口。 */
    public static final class Provider implements JsonModuleProvider {
        @Override
        public Module module() {
            return new StreamJsonModule();
        }
    }
}
