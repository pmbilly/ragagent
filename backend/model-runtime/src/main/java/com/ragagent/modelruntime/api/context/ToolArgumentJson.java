package com.ragagent.modelruntime.api.context;

import java.util.function.UnaryOperator;


/**
 * 工具参数原文的引号段扫描（SQL/JSON 字面量改写共用）。
 */
final class ToolArgumentJson {


    private ToolArgumentJson() {
    }

    /** 引号段扫描：单引号/双引号/反引号，'' 双写与 \\ 转义都留在同一段里。 */
    static String rewriteQuotedText(String text, UnaryOperator<String> rewrite) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char quote = text.charAt(i);
            if (quote != '\'' && quote != '"' && quote != '`') {
                out.append(text.charAt(i));
                i++;
                continue;
            }
            int start = i;
            i++;
            while (i < text.length()) {
                if (text.charAt(i) == '\\' && i + 1 < text.length()) {
                    i += 2;
                    continue;
                }
                if (text.charAt(i) != quote) {
                    i++;
                    continue;
                }
                // SQL 用双写引号（''）转义引号——继续扫同一段字面量
                if (i + 1 < text.length() && text.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                i++;
                break;
            }
            out.append(rewrite.apply(text.substring(start, i)));
        }
        return out.toString();
    }

    static boolean isHttpUrl(String value) {
        String v = value.strip();
        if (v.toLowerCase().startsWith("http://") || v.toLowerCase().startsWith("https://")) {
            return true;
        }
        // scheme 非法（含控制字符等）的值不算 http(s)
        return false;
    }
}
