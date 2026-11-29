package com.ragagent.auth.system.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.auth.api.ParserEngineConfig;
import com.ragagent.framework.jsonbind.JsonMappers;
import java.util.LinkedHashMap;
import java.util.Map;

/** 租户 parser 配置（jsonb / 任意 Java 值）→ parser-engine 契约的 overrides map。 */
public final class ParserEngineOverridesSupport {

    private ParserEngineOverridesSupport() {
    }

    public static Map<String, String> fromConfig(Object config) {
        JsonNode node = JsonMappers.toJsonNode(config);
        if (node == null || node.isNull() || !node.isObject()) {
            return new LinkedHashMap<>();
        }
        Object value = JsonMappers.toJavaValue(node);
        if (!(value instanceof Map<?, ?> map)) {
            return new LinkedHashMap<>();
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> raw = (Map<String, Object>) map;
        return ParserEngineConfig.overridesFrom(raw);
    }
}
