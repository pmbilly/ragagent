package com.ragagent.model.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.model.api.ModelCode;
import com.ragagent.model.dto.ModelDebugRequestPreview.Options;
import java.util.ArrayList;
import java.util.List;

/**
 * 模型调试 multipart 表单的 options/documents 解析（camelCase JSON 字符串）。
 *
 * <p>从控制器私有静态段移出：控制器不再手工 {@code readTree}；错误码/文案不变。</p>
 */
public final class ModelDebugFormSupport {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private ModelDebugFormSupport() {
    }

    /** options JSON 解析：null / 空 → 零值；类型/范围错误 → 400。 */
    public static Options parseOptions(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return new Options("", null, null, null, null);
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(raw);
        } catch (Exception e) {
            throw BizException.of(ModelCode.DEBUG_OPTIONS_MALFORMED, 400);
        }
        if (node == null || node.isNull()) {
            return new Options("", null, null, null, null);
        }
        if (!node.isObject()) {
            throw BizException.of(ModelCode.DEBUG_OPTIONS_OBJECT_REQUIRED, 400);
        }
        String systemPrompt = "";
        Double temperature = null;
        Double topP = null;
        Integer maxTokens = null;
        Boolean thinking = null;
        JsonNode v;
        if ((v = node.get("systemPrompt")) != null && !v.isNull()) {
            if (!v.isTextual()) {
                throw BizException.of(ModelCode.DEBUG_OPTION_SYSTEM_PROMPT_TYPE, 400);
            }
            systemPrompt = v.asText();
        }
        if ((v = node.get("temperature")) != null && !v.isNull()) {
            if (!v.isNumber()) {
                throw BizException.of(ModelCode.DEBUG_OPTION_TEMPERATURE_TYPE, 400);
            }
            temperature = v.asDouble();
        }
        if ((v = node.get("topP")) != null && !v.isNull()) {
            if (!v.isNumber()) {
                throw BizException.of(ModelCode.DEBUG_OPTION_TOP_P_TYPE, 400);
            }
            topP = v.asDouble();
        }
        if ((v = node.get("maxTokens")) != null && !v.isNull()) {
            if (!v.isIntegralNumber()) {
                throw BizException.of(ModelCode.DEBUG_OPTION_MAX_TOKENS_TYPE, 400);
            }
            maxTokens = v.asInt();
        }
        if ((v = node.get("thinking")) != null && !v.isNull()) {
            if (!v.isBoolean()) {
                throw BizException.of(ModelCode.DEBUG_OPTION_THINKING_TYPE, 400);
            }
            thinking = v.asBoolean();
        }
        if (maxTokens != null && (maxTokens < 1 || maxTokens > 8192)) {
            throw BizException.of(ModelCode.DEBUG_MAX_TOKENS_RANGE, 400);
        }
        if (temperature != null && (temperature < 0 || temperature > 2)) {
            throw BizException.of(ModelCode.DEBUG_TEMPERATURE_RANGE, 400);
        }
        if (topP != null && (topP <= 0 || topP > 1)) {
            throw BizException.of(ModelCode.DEBUG_TOP_P_RANGE, 400);
        }
        return new Options(systemPrompt, temperature, topP, maxTokens, thinking);
    }

    /** documents 解析：非法 JSON / 非字符串数组 → 固定文案。 */
    public static List<String> parseDocuments(String raw) {
        JsonNode node;
        try {
            node = MAPPER.readTree(raw);
        } catch (Exception e) {
            throw BizException.of(ModelCode.DEBUG_DOCUMENTS_FORMAT, 400);
        }
        if (node == null || !node.isArray()) {
            throw BizException.of(ModelCode.DEBUG_DOCUMENTS_FORMAT, 400);
        }
        List<String> documents = new ArrayList<>(node.size());
        for (JsonNode item : node) {
            if (!item.isTextual()) {
                throw BizException.of(ModelCode.DEBUG_DOCUMENTS_FORMAT, 400);
            }
            documents.add(item.asText());
        }
        return documents;
    }
}
