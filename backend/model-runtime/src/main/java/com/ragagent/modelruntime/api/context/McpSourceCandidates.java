package com.ragagent.modelruntime.api.context;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MCP 成功结果里的字面 HTTP(S) 链接旁路索引：只产 sidecar 建议，不改结果本体。
 *
 * <p>链接来自外部正文，必须走可抓取 URL 守卫与去重；句柄分配仍归 {@link SourceRegistry}。</p>
 */
final class McpSourceCandidates {

    /** MCP 结果里观察到的字面 HTTP(S) 链接索引上限。 */
    private static final int MAX_MCP_SOURCE_CANDIDATES = 50;

    private static final Pattern MCP_JSON_STRING =
            Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*\"");
    private static final Pattern MCP_URL = Pattern
            .compile("https?://[^\\t\\n\\u000c\\r <>\"'`\\\\，。；！？、（）【】]+");

    private final SourceRegistry sources;

    McpSourceCandidates(SourceRegistry sources) {
        this.sources = sources;
    }

    /** 成功结果里观察到的链接 sidecar；结果本身保持不变。 */
    String candidates(String output) {
        if (!sources.citationsEnabled) {
            return "";
        }
        // 只在用于找链接的草稿副本里解 JSON 字符串转义；外部正文与持久 ToolResult 不动
        String scanned = SourceProtocol.replaceAllFunc(MCP_JSON_STRING, output, token -> {
            JsonNode value = ModelJsonValues.parse(token);
            if (value != null && value.isTextual()) {
                return "\"" + value.asText() + "\"";
            }
            return token;
        });
        Set<String> seen = new LinkedHashSet<>();
        StringBuilder rows = new StringBuilder();
        Matcher m = MCP_URL.matcher(scanned);
        while (m.find()) {
            String match = m.group();
            String rawURL = HtmlCodec.unescape(match);
            rawURL = trimRight(rawURL, ".,;!?");
            // 剥 Markdown/prose 收尾定界符，保留平衡的 URL 括号（如 /wiki/Function_(mathematics)）
            for (String[] pair : new String[][] {{"(", ")"}, {"[", "]"}, {"{", "}"}}) {
                while (rawURL.endsWith(pair[1]) && countOf(rawURL, pair[1]) > countOf(rawURL, pair[0])) {
                    rawURL = rawURL.substring(0, rawURL.length() - pair[1].length());
                }
            }
            if (!isFetchableWebURL(rawURL)) {
                continue;
            }
            String key = SourceProtocol.canonicalWebURL(rawURL);
            if (seen.contains(key)) {
                continue;
            }
            seen.add(key);
            String handle = sources.registerWeb(rawURL, "");
            rows.append("<source id=\"").append(handle).append("\" url=\"")
                    .append(SourceProtocol.escapeAttr(rawURL)).append("\"/>\n");
            if (seen.size() >= MAX_MCP_SOURCE_CANDIDATES) {
                break;
            }
        }
        if (rows.length() == 0) {
            return "";
        }
        return "\n\n<externalSourceCandidates>\n"
                + "System-indexed links from this MCP result. Cite the matching wN only when the result supports the claim; "
                + "a link alone does not mean the linked page was read. Do not use KB cN handles for this external content.\n"
                + rows + "</externalSourceCandidates>";
    }

    /**
     * 可抓取 web URL 守卫：host 非空、无 userinfo、无控制字符、scheme 是
     * http/https（regex 已保证前缀）。
     */
    private static boolean isFetchableWebURL(String rawURL) {
        String rest = rawURL;
        int schemeEnd = rest.indexOf("://");
        if (schemeEnd < 0) {
            return false;
        }
        rest = rest.substring(schemeEnd + 3);
        if (rest.isEmpty()) {
            return false;
        }
        String authority = rest;
        int pathStart = authority.indexOf('/');
        if (pathStart >= 0) {
            authority = authority.substring(0, pathStart);
        }
        if (authority.lastIndexOf('@') >= 0) {
            return false; // 带 userinfo（user@host）的 URL 不处理
        }
        int hash = authority.indexOf('#');
        if (hash >= 0) {
            authority = authority.substring(0, hash);
        }
        int question = authority.indexOf('?');
        if (question >= 0) {
            authority = authority.substring(0, question);
        }
        if (authority.isEmpty()) {
            return false; // Hostname() == ""
        }
        for (int i = 0; i < rawURL.length(); i++) {
            if (rawURL.charAt(i) < 0x20) {
                return false; // 含 ASCII 控制字符的 URL 直接拒绝
            }
        }
        return true;
    }

    static String trimRight(String s, String cutset) {
        int end = s.length();
        while (end > 0 && cutset.indexOf(s.charAt(end - 1)) >= 0) {
            end--;
        }
        return s.substring(0, end);
    }

    static int countOf(String s, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = s.indexOf(sub, idx)) >= 0) {
            count++;
            idx += sub.length();
        }
        return count;
    }
}
