package com.ragagent.datasource.connector.feishu.core;

import java.nio.charset.StandardCharsets;

/**
 * 飞书请求编码：URL 路径/查询转义、字符串切分与截断。
 * 全部静态；自 FeishuSupport 按簇归位。
 */
public final class FeishuRequestCodec {

    private FeishuRequestCodec() {
    }

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    /** 复合 resourceId 的分隔符（{@code spaceId:nodeToken}）。 */
    public static final String FEISHU_WIKI_NODE_RESOURCE_SEPARATOR = ":";

    /**
     * 在<b>第一个</b>分隔符处切分。
     * 没找到分隔符时第二段是空串（不是 null）。
     */
    public static String[] cut(String s, String sep) {
        if (s == null) {
            return new String[]{"", ""};
        }
        int i = s.indexOf(sep);
        if (i < 0) {
            return new String[]{s, ""};
        }
        return new String[]{s.substring(0, i), s.substring(i + sep.length())};
    }

    /**
     * 路径段转义。
     *
     * <p>不转义的字符：{@code A-Za-z0-9} 与 {@code - _ . ~}，外加子分隔符里的
     * {@code $ & + : = @}。{@code / ; , ?} 与其余一切（含空格 → {@code %20}）都转义。</p>
     *
     * <p>飞书文档/表格/media token 都是字母数字，实践中两者结果相同；
     * 用独立实现是为了任何 token 内容都不出岔子（{@code URLEncoder} 在
     * {@code +}、{@code ~}、{@code *} 上的行为与路径段转义不同）。</p>
     */
    public static String pathEscape(String s) {
        return escape(s, false);
    }

    /**
     * 查询串转义。
     * 不转义的只有 {@code A-Za-z0-9-_.~}；空格写成 {@code '+'}；其余 {@code %XX}（大写十六进制）。
     */
    public static String queryEscape(String s) {
        return escape(s, true);
    }

    /**
     * 超长时截断并补 {@code "..."}。
     *
     * <p>按<b>字符</b>而非字节截断（{@link String#substring} 语义）。该串只进日志与错误分类，
     * 且真实场景里前 500/1000 字节多半是 ASCII 的 JSON 骨架，差异不可见。</p>
     */
    public static String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        if (s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen) + "...";
    }

    private static String escape(String s, boolean query) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length);
        for (byte value : bytes) {
            int c = value & 0xFF;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~') {
                sb.append((char) c);
            } else if (query && c == ' ') {
                sb.append('+');
            } else if (!query && (c == '$' || c == '&' || c == '+' || c == ':' || c == '=' || c == '@')) {
                sb.append((char) c);
            } else {
                sb.append('%');
                sb.append(HEX[(c >> 4) & 0xF]);
                sb.append(HEX[c & 0xF]);
            }
        }
        return sb.toString();
    }
}
