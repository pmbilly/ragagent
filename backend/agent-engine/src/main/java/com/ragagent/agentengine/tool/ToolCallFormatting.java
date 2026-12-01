package com.ragagent.agentengine.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.modelruntime.api.ModelContext;
import com.ragagent.modelruntime.api.ToolCall;
import com.ragagent.modelruntime.api.ToolDefinitions;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 工具调用格式化与持久化脱敏：提示文案、data URI 解码、键字节序排序与 span 输入形状。
 */
public final class ToolCallFormatting {

    private static final ObjectMapper JSON = JsonMappers.lenient();

    private ToolCallFormatting() {
    }

    /** 按码点截断 + 尾加 "…"（事件/span 预览共用）。 */
    public static String truncateRunes(String s, int n) {
        if (s == null || n <= 0 || s.isEmpty()) {
            return s == null ? "" : s;
        }
        if (s.codePointCount(0, s.length()) <= n) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, n)) + "…";
    }

    public static byte[] decodeDataURIBytes(String dataURI) {
        if (!dataURI.startsWith("data:")) {
            throw new IllegalArgumentException("not a data URI");
        }
        int idx = dataURI.indexOf(";base64,");
        if (idx < 0) {
            throw new IllegalArgumentException("unsupported data URI encoding (expected base64)");
        }
        String raw = dataURI.substring(idx + 8);
        try {
            return Base64.getDecoder().decode(raw);
        } catch (IllegalArgumentException e) {
            // 一些 MCP 服务器省略尾随 '='——去填充后重试。
            int end = raw.length();
            while (end > 0 && raw.charAt(end - 1) == '=') {
                end--;
            }
            return Base64.getDecoder().decode(raw.substring(0, end));
        }
    }


    /** 内部工具名 → 展示名。 */
    private static final Map<String, String> TOOL_DISPLAY_NAMES = buildToolDisplayNames();

    private static Map<String, String> buildToolDisplayNames() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(ToolDefinitions.TOOL_DISCOVER_MCP_TOOLS, "查看外部工具");
        m.put(ToolDefinitions.TOOL_CALL_MCP_TOOL, "调用外部工具");
        m.put(ToolDefinitions.TOOL_THINKING, "深度思考");
        m.put(ToolDefinitions.TOOL_TODO_WRITE, "制定计划");
        m.put(ToolDefinitions.TOOL_GREP_CHUNKS, "关键词搜索");
        m.put(ToolDefinitions.TOOL_KNOWLEDGE_SEARCH, "知识搜索");
        m.put(ToolDefinitions.TOOL_LIST_KNOWLEDGE_CHUNKS, "查看文档分块");
        m.put(ToolDefinitions.TOOL_QUERY_KNOWLEDGE_GRAPH, "查询知识图谱");
        m.put(ToolDefinitions.TOOL_GET_DOCUMENT_INFO, "获取文档信息");
        m.put(ToolDefinitions.TOOL_SEARCH_CONVERSATIONS, "回顾历史对话");
        m.put(ToolDefinitions.TOOL_SEARCH_MEMORY, "查询长期记忆");
        m.put(ToolDefinitions.TOOL_DATABASE_QUERY, "查询数据");
        m.put(ToolDefinitions.TOOL_DATA_ANALYSIS, "数据分析");
        m.put(ToolDefinitions.TOOL_DATA_SCHEMA, "查看数据结构");
        m.put(ToolDefinitions.TOOL_WEB_SEARCH, "搜索网页");
        m.put(ToolDefinitions.TOOL_WEB_FETCH, "获取网页");
        m.put(ToolDefinitions.LEGACY_TOOL_EXECUTE_SKILL_SCRIPT, "执行技能脚本");
        m.put(ToolDefinitions.LEGACY_TOOL_READ_SKILL, "读取技能");
        m.put(ToolDefinitions.TOOL_READ_FILE, "读取文件");
        m.put(ToolDefinitions.TOOL_LIST_SANDBOX_FILES, "列出沙箱文件");
        m.put(ToolDefinitions.LEGACY_TOOL_READ_SANDBOX_FILE, "读取沙箱文件");
        m.put(ToolDefinitions.TOOL_WRITE_SANDBOX_FILE, "写入沙箱文件");
        m.put(ToolDefinitions.TOOL_EDIT_SANDBOX_FILE, "编辑沙箱文件");
        m.put(ToolDefinitions.TOOL_SHELL_EXEC, "执行沙箱命令");
        return m;
    }

    /** 参数不该进提示的工具（SQL 会泄漏实现细节）。 */
    public static final Map<String, Boolean> TOOL_HINT_SENSITIVE_ARGS = Map.of(
            ToolDefinitions.TOOL_DATABASE_QUERY, true);

    /** 工具调用的人读提示，如 `搜索网页("query")`。 */
    public static String formatToolHint(String name, Map<String, Object> args) {
        String displayName = TOOL_DISPLAY_NAMES.getOrDefault(name, name);
        if (args == null || args.isEmpty() || Boolean.TRUE.equals(TOOL_HINT_SENSITIVE_ARGS.get(name))) {
            return displayName;
        }
        for (Object v : args.values()) {
            if (v instanceof String s) {
                if (s.length() > 40) {
                    s = s.substring(0, 40) + "…";
                }
                return displayName + "(\"" + s + "\")";
            }
        }
        return displayName;
    }

    /** 本轮全部工具调用入口。 */
    public static final Comparator<String> KEY_BYTE_ORDER = (a, b) -> {
        byte[] x = a.getBytes(StandardCharsets.UTF_8);
        byte[] y = b.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(x.length, y.length);
        for (int idx = 0; idx < n; idx++) {
            if (x[idx] != y[idx]) {
                return Integer.compare(x[idx] & 0xFF, y[idx] & 0xFF);
            }
        }
        return Integer.compare(x.length, y.length);
    };

    public static List<String> sortedKeys(Map<String, Object> data) {
        List<String> keys = new ArrayList<>(data.keySet());
        keys.sort(KEY_BYTE_ORDER);
        return keys;
    }

    /** 递归按 UTF-8 字节序排序键（事件 payload 的 map 契约）；null 原样返回。 */
    public static Map<String, Object> deepSortedMap(Map<String, Object> in) {
        if (in == null) {
            return null;
        }
        Map<String, Object> out = new TreeMap<>(KEY_BYTE_ORDER);
        for (Map.Entry<String, Object> e : in.entrySet()) {
            out.put(e.getKey(), deepSortValue(e.getValue()));
        }
        return out;
    }

    private static Object deepSortValue(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new TreeMap<>(KEY_BYTE_ORDER);
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.put(String.valueOf(e.getKey()), deepSortValue(e.getValue()));
            }
            return out;
        }
        if (v instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object item : list) {
                out.add(deepSortValue(item));
            }
            return out;
        }
        return v;
    }

    /** Langfuse 入参双面（model_arguments + resolved_arguments）。 */
    public static Map<String, Object> buildToolSpanInput(ToolCall tc,
            Map<String, Object> resolvedArgs, boolean sensitive) {
        String modelArguments = tc.getModelArguments();
        if (modelArguments == null || modelArguments.isEmpty()) {
            modelArguments = tc.getFunction().getArguments();
        }
        String resolution = tc.getArgumentResolution();
        if (resolution == null || resolution.isEmpty()) {
            resolution = ModelContext.ARGUMENT_RESOLUTION_UNCHANGED;
        }
        if (sensitive) {
            List<String> modelArgKeys = null;
            Object parsed = traceArgumentValue(modelArguments);
            if (parsed instanceof Map<?, ?> m) {
                modelArgKeys = new ArrayList<>();
                for (Object k : m.keySet()) {
                    modelArgKeys.add(String.valueOf(k));
                }
                modelArgKeys.sort(KEY_BYTE_ORDER);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("toolCallId", tc.getId());
            out.put("model_arg_keys", modelArgKeys);
            out.put("resolved_arg_keys", resolvedArgs == null ? List.of() : sortedKeys(resolvedArgs));
            out.put("argument_resolution", resolution);
            out.put("unresolved_handle_count",
                    tc.getUnresolvedHandles() == null ? 0 : tc.getUnresolvedHandles().size());
            out.put("args_redacted", true);
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("toolCallId", tc.getId());
        out.put("model_arguments", traceArgumentValue(modelArguments));
        out.put("resolved_arguments", deepSortedMap(resolvedArgs));
        out.put("argument_resolution", resolution);
        out.put("unresolved_handles", tc.getUnresolvedHandles());
        return out;
    }

    /** 合法 JSON 保结构、坏载荷原样保留。 */
    private static Object traceArgumentValue(String raw) {
        try {
            return JSON.readTree(raw);
        } catch (Exception e) {
            return raw;
        }
    }

    /**
     * 按工具剥离的持久化字段表（引擎侧桥）。本类唯一消费点是 emitToolOutcome：
     * SSE 回放/DB 存储前剥掉大字段。
     */
    private static final Map<String, List<String>> PERSIST_STRIP_FIELDS_BY_TOOL = buildPersistStripByTool();

    private static Map<String, List<String>> buildPersistStripByTool() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put(ToolDefinitions.TOOL_READ_FILE, List.of("content", "content_base64", "instructions"));
        m.put(ToolDefinitions.TOOL_SHELL_EXEC, List.of("content", "content_base64"));
        m.put(ToolDefinitions.LEGACY_TOOL_READ_SANDBOX_FILE, List.of("content", "content_base64"));
        m.put(ToolDefinitions.TOOL_WRITE_SANDBOX_FILE, List.of("content", "content_base64"));
        m.put(ToolDefinitions.TOOL_EDIT_SANDBOX_FILE, List.of("content", "content_base64"));
        return m;
    }

    /** display_type 携带的批量字段剥离表。 */
    private static final Map<String, List<String>> PERSIST_STRIP_FIELDS = Map.of(
            "knowledge_chunks_list", List.of("chunks"),
            "grep_results", List.of("chunkResults"));

    /** 返回一份 DB / SSE 回放安全的 Data 副本。 */
    public static Map<String, Object> sanitizeToolDataForPersist(String toolName, Map<String, Object> data) {
        if (data == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>(data);
        Object displayTypeValue = data.get("displayType");
        String displayType = displayTypeValue instanceof String s ? s.trim() : "";
        List<String> extraOmit = PERSIST_STRIP_FIELDS_BY_TOOL.get(toolName);
        if (extraOmit != null) {
            for (String key : extraOmit) {
                out.remove(key);
            }
        }
        List<String> byDisplay = PERSIST_STRIP_FIELDS.get(displayType);
        if (byDisplay != null) {
            for (String key : byDisplay) {
                out.remove(key);
            }
        }
        return out;
    }
}
