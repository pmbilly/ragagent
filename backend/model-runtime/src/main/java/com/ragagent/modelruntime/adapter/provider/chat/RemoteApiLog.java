package com.ragagent.modelruntime.adapter.provider.chat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.regex.Pattern;

/**
 * RemoteApi 的日志文本整形：data URL 截断与整行长度上限。
 */
final class RemoteApiLog {

    private static final int MAX_DATA_URL_PREVIEW = 128;
    private static final int MAX_LOG_CHARS = 2000;
    private static final Pattern DATA_URL_PATTERN = Pattern.compile("data:[^;]+;base64,[A-Za-z0-9+/=]+");

    private RemoteApiLog() {
    }

    /** 截断 data URL 与整行长度后再落日志。 */
    static String compact(String raw) {
        if (raw == null) {
            return "";
        }
        String masked = DATA_URL_PATTERN.matcher(raw).replaceAll(match -> {
            String value = match.group();
            if (value.length() <= MAX_DATA_URL_PREVIEW) {
                return value;
            }
            return value.substring(0, MAX_DATA_URL_PREVIEW)
                    + "...<omitted " + (value.length() - MAX_DATA_URL_PREVIEW) + " chars>";
        });
        if (masked.length() <= MAX_LOG_CHARS) {
            return masked;
        }
        return masked.substring(0, MAX_LOG_CHARS)
                + "... (truncated, total " + masked.length() + " chars)";
    }

    static String textOrEmpty(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return "";
        }
        return node.textValue();
    }

    static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
