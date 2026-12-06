package com.ragagent.auth.system.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.auth.api.SystemCode;
import com.ragagent.auth.system.dto.SystemSettingRegistry;
import com.ragagent.framework.error.BizException;
import java.util.Base64;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 站点品牌图片（{@code site.logo} / {@code site.icon}）的取值校验。
 *
 * <p>空串表示清除；否则只接受常见图片格式的 base64 data URI，且解码后不超过 128KB。
 * 这两项由设置页上传后以 data URI 写入系统设置，公共读面原样返回给前端。</p>
 */
final class SiteAssetRules {

    private static final Set<String> KEYS = Set.of("site.logo", "site.icon");
    private static final int MAX_BYTES = 128 * 1024;
    private static final Pattern DATA_URI = Pattern.compile(
            "^data:image/(?:png|jpeg|webp|gif|x-icon|vnd\\.microsoft\\.icon|svg\\+xml);base64,"
                    + "([A-Za-z0-9+/]+={0,2})$");

    private SiteAssetRules() {
    }

    static boolean handles(String key) {
        return KEYS.contains(key);
    }

    static void validate(String key, JsonNode rawValue) {
        if (!rawValue.isTextual()) {
            throw BizException.of(SystemCode.SETTING_VALUE_INVALID, 400, key,
                    "expected string, got " + SystemSettingRegistry.jsonTypeLabel(rawValue));
        }
        String value = rawValue.asText();
        if (value.isEmpty()) {
            return;
        }
        Matcher matcher = DATA_URI.matcher(value);
        if (!matcher.matches()) {
            throw BizException.of(SystemCode.SETTING_VALUE_INVALID, 400, key,
                    "expected image data URI (png/jpeg/webp/gif/ico/svg, base64)");
        }
        int bytes;
        try {
            bytes = Base64.getDecoder().decode(matcher.group(1)).length;
        } catch (IllegalArgumentException e) {
            throw BizException.of(SystemCode.SETTING_VALUE_INVALID, 400, key, "invalid base64 payload");
        }
        if (bytes > MAX_BYTES) {
            throw BizException.of(SystemCode.SETTING_VALUE_INVALID, 400, key,
                    "image exceeds " + (MAX_BYTES / 1024) + "KB");
        }
    }
}
