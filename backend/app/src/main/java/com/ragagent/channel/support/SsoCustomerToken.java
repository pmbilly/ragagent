package com.ragagent.channel.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.framework.jsonbind.JsonMappers;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 宿主后端签发的客户身份令牌（{@code payload.signature}，与发布令牌同一套 HMAC 口径）。
 *
 * <h2>形态</h2>
 * <p>令牌 = {@code base64url(JSON)} + {@code "."} + {@code base64url(HMAC-SHA256(secret, channelId + "." + base64url(JSON)))}；
 * JSON 至少含 {@code sub}（宿主域内稳定用户 id）与 {@code iat}（签发秒）；{@code name}/{@code avatar} 可选。</p>
 *
 * <h2>校验口径</h2>
 * <ul>
 *   <li>签名逐个候选密钥比对（当前密钥 + 上一把，支持轮换窗口）；常量时间比较。</li>
 *   <li>{@code iat} 与当前时间相差不超过 {@link #MAX_AGE_SECONDS}，过旧视为无效（把重放窗口限制在 5 分钟内）。</li>
 *   <li>任何解析/校验失败都返回空，由调用方降级为匿名访客——挂件嵌入第三方页面，不能因宿主接入缺陷把聊天打挂。</li>
 * </ul>
 */
public final class SsoCustomerToken {

    /** 令牌有效期上限（秒）：iat 与当前时间差超过该值即视为无效。 */
    public static final int MAX_AGE_SECONDS = 300;

    private static final ObjectMapper MAPPER = JsonMappers.lenient();
    private static final char SEPARATOR = '.';

    private SsoCustomerToken() {
    }

    /** 令牌载荷：宿主用户 id 与可选展示信息。 */
    public record Payload(String subject, String displayName, String avatar, long issuedAt) {
    }

    /** 用给定密钥签发令牌（宿主侧实现的参考形态，服务端测试与示例代码共用）。 */
    public static String sign(String secret, String channelId, String payloadJson) {
        String payloadSegment = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String signature = hmac(secret, channelId + "." + payloadSegment);
        return payloadSegment + SEPARATOR + signature;
    }

    /**
     * 校验令牌：当前密钥与上一把密钥都接受（轮换窗口），失败返回空。
     *
     * @param channel 渠道（提供 channelId 与两把密钥）
     * @param token   宿主传入的令牌原文
     */
    public static Optional<Payload> verify(EmbedChannelEntity channel, String token) {
        if (channel == null || token == null) {
            return Optional.empty();
        }
        String trimmed = token.trim();
        int sep = trimmed.indexOf(SEPARATOR);
        if (sep <= 0 || sep == trimmed.length() - 1) {
            return Optional.empty();
        }
        String payloadSegment = trimmed.substring(0, sep);
        String signature = trimmed.substring(sep + 1);
        if (!matchesAnySecret(channel, payloadSegment, signature)) {
            return Optional.empty();
        }
        return parse(payloadSegment);
    }

    private static boolean matchesAnySecret(EmbedChannelEntity channel, String payloadSegment, String signature) {
        String input = channel.getId() + "." + payloadSegment;
        for (String secret : new String[] {channel.getSsoSecret(), channel.getSsoSecretPrev()}) {
            if (secret == null || secret.isEmpty()) {
                continue;
            }
            if (constantTimeEquals(hmac(secret, input), signature)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<Payload> parse(String payloadSegment) {
        try {
            byte[] raw = Base64.getUrlDecoder().decode(payloadSegment);
            JsonNode node = MAPPER.readTree(new String(raw, StandardCharsets.UTF_8));
            String subject = node.path("sub").asText("").trim();
            if (subject.isEmpty()) {
                return Optional.empty();
            }
            long iat = node.path("iat").asLong(0L);
            long now = Instant.now().getEpochSecond();
            if (iat <= 0L || Math.abs(now - iat) > MAX_AGE_SECONDS) {
                return Optional.empty();
            }
            return Optional.of(new Payload(
                    subject,
                    node.path("name").asText(""),
                    node.path("avatar").asText(""),
                    iat));
        } catch (RuntimeException | IOException e) {
            return Optional.empty();
        }
    }

    private static String hmac(String secret, String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] out = mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) {
            return false;
        }
        int result = 0;
        for (int i = 0; i < a.length(); i++) {
            result |= a.charAt(i) ^ b.charAt(i);
        }
        return result == 0;
    }
}
