package com.ragagent.modelruntime.api.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.jsonbind.ToolJson;
import com.ragagent.modelruntime.api.ChatTool;
import com.ragagent.modelruntime.api.FunctionDef;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * MCP 服务/工具句柄的编解码：msN/mtN 身份表、参数顶层字段改写、目录行与工具 enum 编码。
 *
 * <p>句柄是请求局部身份；本类只管「原始字节保序地换锚」，策略判定仍由 {@link ToolPolicy}
 * 与 {@link Registry} 负责。</p>
 */
final class McpHandleCodec {

    final HandleTable mcpServers = new HandleTable("ms", 0, 1);
    final HandleTable mcpTools = new HandleTable("mt", 0, 1);

    /** 解码文本中的已知 MCP 句柄。 */
    String decodeKnownText(String text) {
        return mcpTools.decodeKnownText(mcpServers.decodeKnownText(text));
    }

    /** MCP 路由身份属于 bridge 而非远端 schema（对照 mcpArgumentTable）。 */
    record McpArgumentTable(String key, HandleTable table) {
    }

    private McpArgumentTable mcpArgumentTable(String toolName) {
        return switch (ToolPolicy.mcpRoutingKeyOf(toolName)) {
            case "serverId" -> new McpArgumentTable("serverId", mcpServers);
            case "toolRef" -> new McpArgumentTable("toolRef", mcpTools);
            default -> null;
        };
    }

    /** 顶层对象的单字段改写；其余值原字节保留。 */
    static String rewriteMCPField(String raw, String key, UnaryOperator<String> rewrite) {
        String result = RawJson.rewriteRawObject(raw, key, rawValue -> {
            JsonNode value = ModelJsonValues.parse(rawValue);
            if (value == null || !value.isTextual()) {
                return null;
            }
            String rewritten = rewrite.apply(value.asText());
            if (rewritten.equals(value.asText())) {
                return null;
            }
            return new RawJson.Raw(ToolJson.write(TextNode.valueOf(rewritten)));
        });
        return result != null ? result : raw;
    }

    static boolean mcpHandleShape(String value, HandleTable table) {
        String prefix = table.store().prefix();
        return value.startsWith(prefix) && StreamDecoder.allDigits(value.substring(prefix.length()));
    }

    private String registerMCPIdentity(HandleTable table, String value) {
        // 回放的当轮结果已编码。绝不为别名再分配别名，包括压缩历史里的未知别名
        if (value == null || value.isEmpty() || mcpHandleShape(value, table)) {
            return value;
        }
        return table.register(value);
    }

    String encodeArguments(String toolName, String raw) {
        McpArgumentTable entry = mcpArgumentTable(toolName);
        if (entry == null) {
            return raw;
        }
        return rewriteMCPField(raw, entry.key(), value -> {
            String handle = entry.table().handle(value);
            return !handle.isEmpty() ? handle : value;
        });
    }

    record DecodedMCP(String arguments, List<String> unresolved) {
    }

    DecodedMCP decodeArguments(String toolName, String raw) {
        McpArgumentTable entry = mcpArgumentTable(toolName);
        if (entry == null) {
            return new DecodedMCP(raw, null);
        }
        List<String> unresolved = new ArrayList<>();
        String decoded = rewriteMCPField(raw, entry.key(), value -> {
            if (!mcpHandleShape(value, entry.table())) {
                return value;
            }
            HandleTable.Resolved durable = entry.table().resolve(value);
            if (durable.ok()) {
                return durable.value();
            }
            unresolved.add(value);
            return value;
        });
        return new DecodedMCP(decoded, unresolved);
    }

    String encodeDirectory(String output) {
        UnaryOperator<String> encodeRow = raw -> rewriteMCPField(raw, "serverId",
                value -> registerMCPIdentity(mcpServers, value));
        UnaryOperator<String> encodeRowBoth = raw -> rewriteMCPField(encodeRow.apply(raw), "toolRef",
                value -> registerMCPIdentity(mcpTools, value));
        Map<String, String> object = RawJson.scanTopLevelObject(output);
        if (object == null || object.isEmpty()) {
            // 校验失败文本以 prose 形式含已知持久标识
            return mcpTools.encodeKnownText(mcpServers.encodeKnownText(output));
        }
        Map<String, String> rebuilt = new LinkedHashMap<>(object);
        for (String key : new String[] {"servers", "tools"}) {
            String raw = rebuilt.get(key);
            if (raw == null) {
                continue;
            }
            List<String> rows = RawJson.scanTopLevelArray(raw);
            if (rows == null) {
                continue;
            }
            List<String> encodedRows = new ArrayList<>(rows.size());
            for (String row : rows) {
                encodedRows.add(encodeRowBoth.apply(row));
            }
            rebuilt.put(key, marshalRawArray(encodedRows));
        }
        // 重组后整体编码，再走一遍行编码
        String encoded = RawJson.marshalObject(rebuilt);
        return encodeRowBoth.apply(encoded);
    }

    /** 原字节元素按紧凑 JSON 数组输出。 */
    static String marshalRawArray(List<String> elements) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < elements.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(elements.get(i));
        }
        return sb.append(']').toString();
    }

    /** 模型面工具清单副本；registry/executor 保留原 UUID enum。 */
    List<ChatTool> encodeTools(List<ChatTool> tools) {
        List<ChatTool> encoded = new ArrayList<>(tools.size());
        for (ChatTool tool : tools) {
            ChatTool copy = new ChatTool();
            copy.setType(tool.getType());
            FunctionDef original = tool.getFunction();
            JsonNode parameters = JsonMappers.toJsonNode(original.getParameters());
            copy.setFunction(new FunctionDef(original.getName(), original.getDescription(),
                    parameters == null ? null : parameters.deepCopy()));
            encoded.add(copy);
        }
        // 先注册路由 enum，与工具描述顺序无关
        for (ChatTool tool : encoded) {
            FunctionDef def = tool.getFunction();
            McpArgumentTable entry = mcpArgumentTable(def.getName());
            if (entry == null) {
                continue;
            }
            JsonNode defParameters = JsonMappers.toJsonNode(def.getParameters());
            String parametersText = defParameters == null ? null : ToolJson.write(defParameters);
            Map<String, String> schema = RawJson.scanTopLevelObject(parametersText);
            if (schema == null || !schema.containsKey("properties")) {
                continue;
            }
            Map<String, String> properties = RawJson.scanTopLevelObject(schema.get("properties"));
            if (properties == null || !properties.containsKey(entry.key())) {
                continue;
            }
            Map<String, String> field = RawJson.scanTopLevelObject(properties.get(entry.key()));
            if (field == null || !field.containsKey("enum")) {
                continue;
            }
            List<String> ids = decodeStringArray(field.get("enum"));
            if (ids == null) {
                continue;
            }
            for (int j = 0; j < ids.size(); j++) {
                ids.set(j, registerMCPIdentity(entry.table(), ids.get(j)));
            }
            // 替换 enum 后逐层按键序重组
            Map<String, String> fieldRewritten = new LinkedHashMap<>(field);
            fieldRewritten.put("enum", ToolJson.write(ModelJsonValues.MAPPER.valueToTree(ids)));
            Map<String, String> propertiesRewritten = new LinkedHashMap<>(properties);
            propertiesRewritten.put(entry.key(), RawJson.marshalObject(fieldRewritten));
            Map<String, String> schemaRewritten = new LinkedHashMap<>(schema);
            schemaRewritten.put("properties", RawJson.marshalObject(propertiesRewritten));
            String marshaled = RawJson.marshalObject(schemaRewritten);
            // FunctionDef.parameters 是 JsonNode：把编出文本保序解析回树，
            // 后续序列化保持同样的键序与数字形态
            def.setParameters(ModelJsonValues.parse(marshaled));
        }
        for (ChatTool tool : encoded) {
            FunctionDef def = tool.getFunction();
            if ("discover_mcp_tools".equals(def.getName())) {
                String[] lines = def.getDescription().split("\n", -1);
                for (int j = 0; j < lines.length; j++) {
                    lines[j] = rewriteMCPField(lines[j], "serverId",
                            value -> registerMCPIdentity(mcpServers, value));
                }
                def.setDescription(String.join("\n", lines));
            } else if (def.getName().startsWith("mcp_") && def.getDescription().startsWith("[MCP service ")) {
                int cut = def.getDescription().indexOf(" (external)] ");
                if (cut < 0) {
                    continue;
                }
                String prefix = def.getDescription().substring(0, cut);
                String body = def.getDescription().substring(cut + " (external)] ".length());
                def.setDescription(encodeRoutingText(prefix) + " (external)] " + body);
            }
        }
        return encoded;
    }

    /** 解码一个 JSON 字符串数组的原始文本；任何元素非字符串返回 null。 */
    static List<String> decodeStringArray(String raw) {
        JsonNode node = ModelJsonValues.parse(raw);
        if (node == null || !node.isArray()) {
            return null;
        }
        ArrayNode array = (ArrayNode) node;
        List<String> ids = new ArrayList<>(array.size());
        for (JsonNode id : array) {
            if (!id.isTextual()) {
                return null;
            }
            ids.add(id.asText());
        }
        return ids;
    }

    /** 运行时上下文文本只压缩系统私有的路由语法。 */
    String encodeRoutingText(String text) {
        for (HandleStore.Pair<Void> pair : mcpServers.store().pairs()) {
            text = text.replace(
                    "serverId=" + ToolJson.quoted(pair.value),
                    "serverId=" + ToolJson.quoted(pair.handle));
        }
        return text;
    }

}
