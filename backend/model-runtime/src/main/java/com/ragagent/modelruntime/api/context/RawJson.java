package com.ragagent.modelruntime.api.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.ragagent.framework.jsonbind.ToolJson;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 保留原始字节的顶层 JSON 对象：未触及的值原字节输出，触及的值替换后编码；键按字节序排序。
 */
final class RawJson {

    private RawJson() {
    }

    /** 替换结果：Raw 表示新的原文字节；null 表示不修改。 */
    record Raw(String text) {
    }

    interface ValueRewriter {
        /** 输入是该键的原始 JSON 值文本；返回新 Raw 或 null（不改）。 */
        Raw rewrite(String rawValue);
    }

    /**
     * 解析顶层对象（键 → 原始值文本，重复键后写覆盖），
     * 把 childKey 的原始值交给 rewriter；有替换时按键序重组对象。
     * 解析失败 / 不是对象 / 缺键 / 无替换 → 返回 null（调用方保留原文）。
     */
    static String rewriteRawObject(String raw, String childKey, ValueRewriter rewriter) {
        Map<String, String> object = scanTopLevelObject(raw);
        if (object == null || !object.containsKey(childKey)) {
            return null;
        }
        Raw replacement = rewriter.rewrite(object.get(childKey));
        if (replacement == null) {
            return null;
        }
        return marshalObjectWithReplacement(object, childKey, replacement.text());
    }

    /** 按键序重组对象，childKey（若存在）用 replacement，其余原字节。 */
    static String marshalObjectWithReplacement(Map<String, String> object, String childKey, String replacement) {
        List<String> sortedKeys = new ArrayList<>(object.keySet());
        Collections.sort(sortedKeys);
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        boolean first = true;
        for (String key : sortedKeys) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(ToolJson.write(TextNode.valueOf(key)));
            sb.append(':');
            sb.append(key.equals(childKey) ? replacement : object.get(key));
        }
        sb.append('}');
        return sb.toString();
    }

    /** 顶层对象重组：键序排序、值原字节。 */
    static String marshalObject(Map<String, String> object) {
        List<String> sortedKeys = new ArrayList<>(object.keySet());
        Collections.sort(sortedKeys);
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        boolean first = true;
        for (String key : sortedKeys) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(ToolJson.write(TextNode.valueOf(key)));
            sb.append(':');
            sb.append(object.get(key));
        }
        sb.append('}');
        return sb.toString();
    }

    /**
     * 把顶层 JSON 对象扫描成 (键, 原始值文本) 序。字符串按 JSON 语法扫描
     * （转义感知），值段按括号深度扫描。不是对象或语法错误返回 null。
     */
    static Map<String, String> scanTopLevelObject(String raw) {
        if (raw == null) {
            return null;
        }
        int[] pos = {0};
        skipWs(raw, pos);
        if (pos[0] >= raw.length() || raw.charAt(pos[0]) != '{') {
            return null;
        }
        pos[0]++;
        Map<String, String> out = new LinkedHashMap<>();
        skipWs(raw, pos);
        if (pos[0] < raw.length() && raw.charAt(pos[0]) == '}') {
            return out;
        }
        while (pos[0] < raw.length()) {
            skipWs(raw, pos);
            // 键：JSON 字符串
            if (pos[0] >= raw.length() || raw.charAt(pos[0]) != '"') {
                return null;
            }
            int keyStart = pos[0];
            if (!skipString(raw, pos)) {
                return null;
            }
            String keyLiteral = raw.substring(keyStart, pos[0]);
            JsonNode keyNode = ModelJsonValues.parse(keyLiteral);
            if (keyNode == null || !keyNode.isTextual()) {
                return null;
            }
            String key = keyNode.asText();
            skipWs(raw, pos);
            if (pos[0] >= raw.length() || raw.charAt(pos[0]) != ':') {
                return null;
            }
            pos[0]++;
            skipWs(raw, pos);
            int valueStart = pos[0];
            if (!skipValue(raw, pos)) {
                return null;
            }
            out.put(key, raw.substring(valueStart, pos[0]));
            skipWs(raw, pos);
            if (pos[0] < raw.length() && raw.charAt(pos[0]) == ',') {
                pos[0]++;
                continue;
            }
            if (pos[0] < raw.length() && raw.charAt(pos[0]) == '}') {
                pos[0]++;
                return out;
            }
            return null;
        }
        return null;
    }

    /**
     * 把顶层 JSON 数组扫描成元素原始文本序。
     * 不是数组或语法错误返回 null。
     */
    static List<String> scanTopLevelArray(String raw) {
        if (raw == null) {
            return null;
        }
        int[] pos = {0};
        skipWs(raw, pos);
        if (pos[0] >= raw.length() || raw.charAt(pos[0]) != '[') {
            return null;
        }
        pos[0]++;
        List<String> out = new ArrayList<>();
        skipWs(raw, pos);
        if (pos[0] < raw.length() && raw.charAt(pos[0]) == ']') {
            pos[0]++;
            return out;
        }
        while (pos[0] < raw.length()) {
            skipWs(raw, pos);
            int start = pos[0];
            if (!skipValue(raw, pos)) {
                return null;
            }
            out.add(raw.substring(start, pos[0]));
            skipWs(raw, pos);
            if (pos[0] < raw.length() && raw.charAt(pos[0]) == ',') {
                pos[0]++;
                continue;
            }
            if (pos[0] < raw.length() && raw.charAt(pos[0]) == ']') {
                pos[0]++;
                return out;
            }
            return null;
        }
        return null;
    }

    private static void skipWs(String s, int[] pos) {
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                pos[0]++;
            } else {
                break;
            }
        }
    }

    /** 从 pos 的 '"' 起扫描 JSON 字符串到闭引号；转义感知。 */
    private static boolean skipString(String s, int[] pos) {
        pos[0]++; // 开引号
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]);
            if (c == '\\') {
                pos[0] += 2;
                continue;
            }
            if (c == '"') {
                pos[0]++;
                return true;
            }
            pos[0]++;
        }
        return false;
    }

    /** 扫过一个完整 JSON 值（对象/数组/字符串/数字/true/false/null）。 */
    private static boolean skipValue(String s, int[] pos) {
        if (pos[0] >= s.length()) {
            return false;
        }
        char c = s.charAt(pos[0]);
        switch (c) {
            case '"' -> {
                return skipString(s, pos);
            }
            case '{', '[' -> {
                int depth = 0;
                while (pos[0] < s.length()) {
                    char d = s.charAt(pos[0]);
                    if (d == '"') {
                        if (!skipString(s, pos)) {
                            return false;
                        }
                        continue;
                    }
                    if (d == '{' || d == '[') {
                        depth++;
                    } else if (d == '}' || d == ']') {
                        depth--;
                        if (depth == 0) {
                            pos[0]++;
                            return true;
                        }
                    }
                    pos[0]++;
                }
                return false;
            }
            default -> {
                // 数字 / true / false / null：扫到结构性终止符
                int start = pos[0];
                while (pos[0] < s.length()) {
                    char d = s.charAt(pos[0]);
                    if (d == ',' || d == '}' || d == ']' || d == ' ' || d == '\t' || d == '\n' || d == '\r') {
                        break;
                    }
                    pos[0]++;
                }
                return pos[0] > start;
            }
        }
    }
}
