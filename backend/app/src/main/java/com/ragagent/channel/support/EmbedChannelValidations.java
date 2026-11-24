package com.ragagent.channel.support;

import java.net.URI;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/**
 * embed 渠道配置值的形态校验：webhook URL（scheme/host 形态 + 私网段拒绝）与
 * launcher 图标（base64 data URL）。错误文案由 {@link EmbedError} 统一承载，
 * 文案被金片钉死，改动即契约变更。
 */
public final class EmbedChannelValidations {

    private EmbedChannelValidations() {
    }

    private static final int MAX_LAUNCHER_ICON_BYTES = 200 * 1024;

    /** webhook URL 校验（scheme/host 形态 + 私网段拒绝）。 */
    public static void validateWebhookUrl(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        URI parsed;
        try {
            parsed = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw EmbedError.webhookInvalid("webhook URL must be a valid http(s) URL");
        }
        if (parsed.getHost() == null || parsed.getHost().isEmpty()) {
            throw EmbedError.webhookInvalid("webhook URL must be a valid http(s) URL");
        }
        String scheme = parsed.getScheme() == null ? "" : parsed.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw EmbedError.webhookInvalid("webhook URL must use http or https");
        }
        // SSRF：host 落私网/本机/非法 IP 即拒绝（不白名单且私网 →
        // "host is not allowed"）。dev 环境 公开域名不落 SSRF 分支，
        // golden 的 ftp:// 用例在 scheme 检查已被拒。
        if (isPrivateHost(parsed.getHost())) {
            throw EmbedError.webhookInvalid("host resolves to a private or reserved address");
        }
    }

    private static boolean isPrivateHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(h) || h.equals("127.0.0.1") || h.equals("::1") || h.endsWith(".local")) {
            return true;
        }
        if (h.startsWith("10.") || h.startsWith("192.168.")) {
            return true;
        }
        if (h.startsWith("172.")) {
            int dot = h.indexOf('.', 4);
            if (dot > 4) {
                try {
                    int second = Integer.parseInt(h.substring(4, dot));
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
        }
        if (h.startsWith("169.254.") || h.startsWith("0.")) {
            return true;
        }
        return false;
    }

    /** launcher 图标校验（base64 data URL，png/jpeg/svg/webp，大小上限）。 */
    public static void validateLauncherIcon(String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        String prefixPattern = "data:image/(png|jpeg|svg+xml|webp);base64,";
        Matcher m = Pattern.compile("^" + prefixPattern).matcher(value);
        if (!m.find()) {
            throw EmbedError.iconInvalid("must be a base64 data URL of png/jpeg/svg/webp");
        }
        int headerEnd = m.end();
        if (value.length() - headerEnd > (MAX_LAUNCHER_ICON_BYTES / 3 + 1) * 4) {
            throw EmbedError.iconInvalid("image exceeds " + MAX_LAUNCHER_ICON_BYTES + " bytes");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(value.substring(headerEnd));
            if (decoded.length > MAX_LAUNCHER_ICON_BYTES) {
                throw EmbedError.iconInvalid("image exceeds " + MAX_LAUNCHER_ICON_BYTES + " bytes");
            }
        } catch (IllegalArgumentException e) {
            throw EmbedError.iconInvalid("invalid base64 payload");
        }
    }
}
