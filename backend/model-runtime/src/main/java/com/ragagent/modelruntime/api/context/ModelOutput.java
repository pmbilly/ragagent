package com.ragagent.modelruntime.api.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.modelruntime.api.ToolResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 给 LLM 的紧凑、以 source 为中心的工具结果渲染。规范的 ToolResult.Output 保持不动，供 UI/日志/存储。
 */
final class ModelOutput {

    private ModelOutput() {
    }

    /** 工具结果的模型面渲染入口。 */
    static String modelOutput(SourceRegistry r, ToolResult result) {
        if (result == null) {
            return "";
        }
        // 当前源工具的遗留格式输出同样是证据。仅回放注册绝不授予该资格
        if (result.isSuccess()) {
            r.registerLegacyToolReferences(result.getOutput(), true);
            ToolResult copy = copyOf(result);
            copy.setOutput(r.compactPublicCitations(result.getOutput(), true));
            result = copy;
        }
        String displayType = stringValue(result.getData(), "displayType");
        if ("web_fetch_results".equals(displayType)) {
            return WebToolRendering.modelWebFetchOutput(r, mapsValue(result.getData().get("results")), result.getOutput());
        }
        if (!result.isSuccess()) {
            return failedToolModelText(result.getOutput(), result.getError());
        }
        switch (displayType) {
            case "grep_results":
                return KnowledgeToolRendering.modelKnowledgeOutput(r, "keyword", mapsValue(result.getData().get("chunkResults")), result.getOutput());
            case "search_results":
                return KnowledgeToolRendering.modelKnowledgeOutput(r, "semantic", mapsValue(result.getData().get("results")), result.getOutput());
            case "knowledge_chunks_list":
                return KnowledgeToolRendering.modelKnowledgeChunksOutput(r, result.getData(), result.getOutput());
            case "document_info":
                return KnowledgeToolRendering.modelDocumentInfoOutput(r, mapsValue(result.getData().get("documents")), result.getOutput());
            case "graph_query_results":
                return KnowledgeToolRendering.modelKnowledgeOutput(r, "graph", mapsValue(result.getData().get("results")), result.getOutput());
            case "web_search_results":
                return WebToolRendering.modelWebSearchOutput(r, mapsValue(result.getData().get("results")), result.getOutput());
            case "database_query":
                return DatabaseToolRendering.modelDatabaseQueryOutput(r, mapsValue(result.getData().get("rows")), result.getOutput());
            default:
                r.registerLabeledReferences(result.getOutput());
                registerStructuredReferences(r, result.getOutput());
                return r.compactKnownText(result.getOutput());
        }
    }

    private static ToolResult copyOf(ToolResult result) {
        ToolResult copy = new ToolResult();
        copy.setOutputFiles(result.getOutputFiles());
        copy.setSuccess(result.isSuccess());
        copy.setOutput(result.getOutput());
        copy.setData(result.getData());
        copy.setError(result.getError());
        copy.setImages(result.getImages());
        return copy;
    }

    /** 从 JSON 工具结果里显式标记的键下登记持久 ID。 */
    static void registerStructuredReferences(SourceRegistry r, String raw) {
        JsonNode value = ModelJsonValues.parse(raw);
        if (value == null) {
            return;
        }
        walkStructured(r, "", value);
    }

    private static void walkStructured(SourceRegistry r, String key, JsonNode value) {
        if (value.isTextual()) {
            r.registerSourceIdByKey(key, value.asText(), true);
        } else if (value.isArray()) {
            for (JsonNode item : value) {
                walkStructured(r, key, item);
            }
        } else if (value.isObject()) {
            var fields = value.fields();
            while (fields.hasNext()) {
                var e = fields.next();
                walkStructured(r, e.getKey(), e.getValue());
            }
        }
    }

    static String failedToolModelText(String output, String errMsg) {
        output = output == null ? "" : output.strip();
        errMsg = errMsg == null ? "" : errMsg.strip();
        if (output.isEmpty() && errMsg.isEmpty()) {
            return "Error: tool call failed";
        }
        if (output.isEmpty()) {
            return "Error: " + errMsg;
        }
        if (errMsg.isEmpty() || output.contains(errMsg)) {
            return output;
        }
        return output + "\n\nError: " + errMsg;
    }

    // ── map 取值助手（mapsValue/stringValue/intValue/boolValue/stringSliceValue） ──

    private static JsonNode toNode(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof JsonNode n) {
            return n;
        }
        return ModelJsonValues.MAPPER.valueToTree(value);
    }

    /**
     * mapsValue：值规整为行列表，每行一个 string→JsonNode 映射；非数组或元素
     * 非对象 → null。行用可变 LinkedHashMap（knowledge_chunks_list 会就地补键）。
     */
    static List<Map<String, JsonNode>> mapsValue(Object value) {
        JsonNode tree = toNode(value);
        if (tree == null || tree.isNull() || !tree.isArray()) {
            return null;
        }
        List<Map<String, JsonNode>> rows = new ArrayList<>(tree.size());
        for (JsonNode item : tree) {
            if (!item.isObject()) {
                return null;
            }
            Map<String, JsonNode> row = new LinkedHashMap<>();
            var fields = item.fields();
            while (fields.hasNext()) {
                var e = fields.next();
                row.put(e.getKey(), e.getValue());
            }
            rows.add(row);
        }
        return rows;
    }

    static String stringValue(Map<String, ?> values, String key) {
        if (values == null) {
            return "";
        }
        Object value = values.get(key);
        if (value instanceof String s) {
            return s;
        }
        if (value instanceof JsonNode n && n.isTextual()) {
            return n.asText();
        }
        return "";
    }

    static int intValue(Map<String, ?> values, String key) {
        if (values == null) {
            return 0;
        }
        Object value = values.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof JsonNode n && n.isNumber()) {
            return n.intValue();
        }
        return 0;
    }

    static boolean boolValue(Map<String, ?> values, String key) {
        if (values == null) {
            return false;
        }
        Object value = values.get(key);
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof JsonNode n && n.isBoolean()) {
            return n.asBoolean();
        }
        return false;
    }

    /** stringSliceValue：值规整为字符串列表；失败 → 空列表（空列表 = 零次循环）。 */
    static List<String> stringSliceValue(JsonNode value) {
        if (value == null || value.isNull() || !value.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>(value.size());
        for (JsonNode item : value) {
            if (!item.isTextual()) {
                return List.of();
            }
            values.add(item.asText());
        }
        return values;
    }

    /** 取 URL 的 host（本包只用于 domain 行）。 */
    static String urlHostname(String rawURL) {
        String rest = rawURL;
        int schemeEnd = rest.indexOf("://");
        if (schemeEnd >= 0) {
            rest = rest.substring(schemeEnd + 3);
        }
        int pathStart = rest.indexOf('/');
        String authority = pathStart < 0 ? rest : rest.substring(0, pathStart);
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        int hash = authority.indexOf('#');
        if (hash >= 0) {
            authority = authority.substring(0, hash);
        }
        int colon = authority.lastIndexOf(':');
        // 多冒号视为 IPv6 字面量，不做端口切分
        if (colon >= 0 && authority.indexOf(':') == colon) {
            authority = authority.substring(0, colon);
        }
        return authority;
    }
    record Truncated(String value, boolean truncated) {
    }

    static Truncated truncateModelEvidence(String value, int maxRunes) {
        int runeCount = value.codePointCount(0, value.length());
        if (runeCount <= maxRunes) {
            return new Truncated(value, false);
        }
        if (maxRunes <= 0) {
            return new Truncated("", true);
        }
        return new Truncated(substringByCodePoints(value, 0, maxRunes), true);
    }

    static String substringByCodePoints(String value, int from, int toExclusive) {
        return value.substring(
                value.offsetByCodePoints(0, from),
                value.offsetByCodePoints(0, toExclusive));
    }

    /**
     * 失败工具调用的模型面文本。脚本/shell 失败的有用
     * 诊断在 Output（stdout/stderr），Error 常常只是 "exited with code 1" 加重试提示。
     */
}
