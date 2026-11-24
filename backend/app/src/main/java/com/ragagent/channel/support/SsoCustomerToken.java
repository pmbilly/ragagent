package com.ragagent.channel.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.jsonbind.JsonMappers;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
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
 *   <li>验签入口是解密后的 {@link SecretView}（渠道实体里存的是密文，解密由
 *       {@code EmbedSecretCodec} 负责），本类不接触密文。</li>
 *   <li>签名逐个候选密钥比对（当前密钥 + 上一把，支持轮换窗口）；常量时间比较。
 *       旧密钥只在一个明确的时间窗内可验签：{@code previousExpiresAt} 为空即视为不可用
 *       （轮换必须给出到期时刻，"没有期限"等于永不切断）。</li>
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

    /** 验签用的密钥视图：解密后的当前/上一把密钥与旧钥到期时刻（{@code EmbedSecretCodec.viewOf} 的产物）。 */
    public record SecretView(String channelId, String current, String previous, OffsetDateTime previousExpiresAt) {

        public SecretView {
            channelId = channelId == null ? "" : channelId;
            current = current == null ? "" : current;
            previous = previous == null ? "" : previous;
        }
    }

    /** 用给定密钥签发令牌（宿主侧实现的参考形态，服务端测试与示例代码共用）。 */
    public static String sign(String secret, String channelId, String payloadJson) {
        String payloadSegment = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String signature = hmac(secret, channelId + "." + payloadSegment);
        return payloadSegment + SEPARATOR + signature;
    }

    /**
     * 校验令牌：当前密钥与到期窗口内的上一把密钥都接受，失败返回空。
     *
     * @param secrets 渠道密钥视图（解密后的明文）
     * @param token   宿主传入的令牌原文
     */
    public static Optional<Payload> verify(SecretView secrets, String token) {
        if (secrets == null || token == null) {
            return Optional.empty();
        }
        String trimmed = token.trim();
        int sep = trimmed.indexOf(SEPARATOR);
        if (sep <= 0 || sep == trimmed.length() - 1) {
            return Optional.empty();
        }
        String payloadSegment = trimmed.substring(0, sep);
        String signature = trimmed.substring(sep + 1);
        if (!matchesAnySecret(secrets, payloadSegment, signature)) {
            return Optional.empty();
        }
        return parse(payloadSegment);
    }

    private static boolean matchesAnySecret(SecretView secrets, String payloadSegment, String signature) {
        String input = secrets.channelId() + "." + payloadSegment;
        if (matches(secrets.current(), input, signature)) {
            return true;
        }
        // 旧密钥只在过渡窗口内有效：没有到期时刻即视为不存在，轮换才能真正"切断原文"。
        if (prevSecretUsable(secrets) && matches(secrets.previous(), input, signature)) {
            return true;
        }
        return false;
    }

    /** 旧密钥是否仍在过渡窗口内（到期时刻为空 = 不可用）。 */
    private static boolean prevSecretUsable(SecretView secrets) {
        if (secrets.previous().isEmpty()) {
            return false;
        }
        OffsetDateTime expiresAt = secrets.previousExpiresAt();
        return expiresAt != null && OffsetDateTime.now().isBefore(expiresAt);
    }

    private static boolean matches(String secret, String input, String signature) {
        if (secret == null || secret.isEmpty()) {
            return false;
        }
        return constantTimeEquals(hmac(secret, input), signature);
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
