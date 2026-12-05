package com.ragagent.channel.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.framework.jsonbind.Hs256Jws;
import java.time.Instant;
import java.time.OffsetDateTime;

/**
 * 宿主后端签发的客户身份断言：**标准 JWS（HS256）**，宿主用任何 JWT 库都能签。
 *
 * <h2>断言契约（签发方视角）</h2>
 * <ul>
 *   <li>{@code aud} = 渠道 id（必填，逐字等于 {@code embed_channels.id}）；</li>
 *   <li>{@code sub} = 宿主域内稳定用户 id（必填，1–128 字符，无控制字符）；</li>
 *   <li>{@code iat}/{@code exp} 必填：{@code exp} 未过期，且 {@code exp - iat ≤ 300} 秒，
 *       {@code iat} 最多比当前时间晚 60 秒（时钟偏差容忍）；</li>
 *   <li>{@code iss} 可选（宿主身份域/品牌方；缺省由客户域回落 {@code tenant:<tenantId>}，
 *       显式给出时同一 issuer 下跨租户共享 passport）；</li>
 *   <li>{@code phone} + {@code phone_country_code} 可选（区号纯数字 1–8 位；<b>只给号码
 *       不给区号按缺失处理</b>，不猜默认国家）；{@code email} 可选；</li>
 *   <li>{@code jti} 不校验（断言不进浏览器，无需防重放）；</li>
 *   <li>{@code name}（可选展示名，超 255 忽略）、{@code picture}（可选头像，须 http(s) 且
 *       ≤500 字符，否则忽略）；</li>
 *   <li>密钥字节：控制台展示的密钥串**原样按 UTF-8 取字节**，不做 base64 解码。</li>
 * </ul>
 *
 * <h2>校验口径</h2>
 * <ul>
 *   <li>算法固定 HS256：解析密钥就是 HS256 密钥，其他算法在签名校验处失败；</li>
 *   <li>签名先对当前密钥比对，再到期窗口内的上一把（{@link SecretView#previousExpiresAt}
 *       为空即不可用）；</li>
 *   <li>结果带原因码（{@link Rejection}）——调用方按模式决定降级匿名还是拒绝，
 *       失败不再是不可见的。</li>
 * </ul>
 *
 * <p>{@link #sign} 是宿主侧实现的参考形态（服务端测试、控制台示例与文档共用同一式）。
 * 解析/签名走 {@link Hs256Jws}，不再依赖通用 JWT 库（HS256 任意长度密钥契约）。</p>
 */
public final class CustomerIdentityToken {

    /** 断言寿命上限（秒）：exp − iat 超过即拒绝。 */
    public static final int MAX_LIFETIME_SECONDS = 300;

    /** iat 允许超前当前时间的秒数（时钟偏差容忍）。 */
    public static final int MAX_CLOCK_SKEW_SECONDS = 60;

    private static final int MAX_SUBJECT_LENGTH = 128;
    private static final int MAX_NAME_LENGTH = 255;
    private static final int MAX_PICTURE_LENGTH = 500;
    private static final int MAX_ISSUER_LENGTH = 128;
    private static final int MAX_PHONE_LENGTH = 32;
    private static final int MAX_EMAIL_LENGTH = 255;

    private CustomerIdentityToken() {
    }

    /** 校验失败原因码。 */
    public enum Rejection {
        /** 不是合法 JWS（结构/JSON/缺 iat）。 */
        malformed,
        /** 两把候选密钥都验不过签名。 */
        bad_signature,
        /** aud 与渠道不匹配。 */
        wrong_channel,
        /** exp 已过。 */
        expired,
        /** iat 超前超过时钟偏差容忍（或 nbf 在未来）。 */
        not_yet_valid,
        /** exp − iat 超过寿命上限。 */
        lifetime_too_long,
        /** sub 缺失/空白/超长/含控制字符。 */
        invalid_subject,
        /** iss 超长或含控制字符（显式声明的身份域不合规）。 */
        invalid_issuer,
        /** 渠道为 anonymous 模式（调用方 L4 消费；本类不判定）。 */
        mode_anonymous
    }

    /** 校验用的密钥视图：解密后的当前/上一把密钥与旧钥到期时刻（{@code EmbedSecretCodec.viewOf} 的产物）。 */
    public record SecretView(String channelId, String current, String previous, OffsetDateTime previousExpiresAt) {

        public SecretView {
            channelId = channelId == null ? "" : channelId;
            current = current == null ? "" : current;
            previous = previous == null ? "" : previous;
        }
    }

    /** 断言载荷：宿主用户 id、可选展示信息与可选身份事实（忽略型 claim 不合法时为空串）。 */
    public record Payload(String subject, String displayName, String avatar,
                          String issuer, String phoneCountryCode, String phone, String email) {
    }

    /** 校验结果：payload 与 rejection 恰有一个非空。 */
    public record Verification(Payload payload, Rejection rejection) {

        static Verification of(Payload payload) {
            return new Verification(payload, null);
        }

        static Verification reject(Rejection rejection) {
            return new Verification(null, rejection);
        }
    }

    /**
     * 宿主侧参考实现：签一张最小合法断言（aud/sub/iat/exp/name；寿命即 ttl 秒）。
     */
    public static String sign(String secret, String channelId, String subject, String displayName,
                              long ttlSeconds) {
        Instant now = Instant.now();
        ObjectNode claims = JsonNodeFactory.instance.objectNode();
        claims.putArray("aud").add(channelId);
        claims.put("sub", subject);
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plusSeconds(ttlSeconds).getEpochSecond());
        if (displayName != null && !displayName.isEmpty()) {
            claims.put("name", displayName);
        }
        return Hs256Jws.sign(secret, claims);
    }

    /**
     * 校验断言：当前密钥与到期窗口内的上一把都接受；失败返回带原因码的 {@link Verification}。
     */
    public static Verification verify(SecretView secrets, String token) {
        if (secrets == null || token == null || token.trim().isEmpty()) {
            return Verification.reject(Rejection.malformed);
        }
        if (secrets.current().isEmpty()) {
            return Verification.reject(Rejection.bad_signature);
        }
        // ① 签名/结构：先当前密钥，再到期窗口内的上一把
        Hs256Jws.Result parsed = Hs256Jws.verify(secrets.current(), token);
        if (!parsed.ok() && prevSecretUsable(secrets)) {
            parsed = Hs256Jws.verify(secrets.previous(), token);
        }
        if (!parsed.ok()) {
            return Verification.reject(rejectionOf(parsed.failure()));
        }
        JsonNode claims = parsed.claims();

        // ② aud：逐字等于渠道 id
        if (!secrets.channelId().equals(firstAudience(claims.get("aud")))) {
            return Verification.reject(Rejection.wrong_channel);
        }
        // ③ iat：必填，超前不超过时钟偏差容忍
        JsonNode iatNode = claims.get("iat");
        if (iatNode == null || !iatNode.canConvertToLong()) {
            return Verification.reject(Rejection.malformed);
        }
        long iat = iatNode.asLong();
        if (iat > Instant.now().getEpochSecond() + MAX_CLOCK_SKEW_SECONDS) {
            return Verification.reject(Rejection.not_yet_valid);
        }
        // ④ 寿命：exp − iat ≤ 上限（exp 未过期已由 JWS 校验器保证）
        JsonNode expNode = claims.get("exp");
        if (expNode == null || !expNode.canConvertToLong()
                || expNode.asLong() - iat > MAX_LIFETIME_SECONDS) {
            return Verification.reject(Rejection.lifetime_too_long);
        }
        // ⑤ sub：非空白、≤128、无控制字符
        String subject = claims.path("sub").asText("").trim();
        if (subject.isEmpty() || subject.length() > MAX_SUBJECT_LENGTH || hasControlChars(subject)) {
            return Verification.reject(Rejection.invalid_subject);
        }
        // ⑥ iss：可选；显式给出时必须合规（不合规拒绝，而不是回落租户域——那会把用户写进另一个身份空间）
        String issuer = claims.path("iss").asText("").trim();
        if (!issuer.isEmpty()
                && (issuer.length() > MAX_ISSUER_LENGTH || hasControlChars(issuer))) {
            return Verification.reject(Rejection.invalid_issuer);
        }
        return Verification.of(new Payload(subject, displayName(claims), avatar(claims),
                issuer, countryCode(claims), phone(claims), email(claims)));
    }

    private static Rejection rejectionOf(Hs256Jws.Failure failure) {
        return switch (failure) {
            case malformed -> Rejection.malformed;
            case bad_signature -> Rejection.bad_signature;
            case expired -> Rejection.expired;
            case not_yet_valid -> Rejection.not_yet_valid;
        };
    }

    private static String firstAudience(JsonNode aud) {
        if (aud == null) {
            return "";
        }
        if (aud.isTextual()) {
            return aud.asText();
        }
        if (aud.isArray() && aud.size() > 0 && aud.get(0).isTextual()) {
            return aud.get(0).asText();
        }
        return "";
    }

    private static String displayName(JsonNode claims) {
        String name = str(claims.get("name"));
        return name.length() <= MAX_NAME_LENGTH ? name : "";
    }

    private static String avatar(JsonNode claims) {
        String picture = str(claims.get("picture"));
        boolean http = picture.startsWith("http://") || picture.startsWith("https://");
        return http && picture.length() <= MAX_PICTURE_LENGTH ? picture : "";
    }

    /** 手机号 claim：trim 后 ≤32 且无控制字符，否则按缺失（归一化在客户域做）。 */
    private static String phone(JsonNode claims) {
        String phone = str(claims.get("phone")).trim();
        return phone.length() <= MAX_PHONE_LENGTH && !hasControlChars(phone) ? phone : "";
    }

    /** 区号 claim：trim 后 ≤8 且无控制字符，否则按缺失。 */
    private static String countryCode(JsonNode claims) {
        String code = str(claims.get("phone_country_code")).trim();
        return code.length() <= 8 && !hasControlChars(code) ? code : "";
    }

    /** 邮箱 claim：≤255、含 @、无控制字符，否则按缺失。 */
    private static String email(JsonNode claims) {
        String email = str(claims.get("email")).trim();
        return email.length() <= MAX_EMAIL_LENGTH && email.indexOf('@') > 0
                && !hasControlChars(email) ? email : "";
    }

    private static String str(JsonNode value) {
        return value == null || value.isNull() ? "" : value.asText();
    }

    private static boolean hasControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                return true;
            }
        }
        return false;
    }

    private static boolean prevSecretUsable(SecretView secrets) {
        if (secrets.previous().isEmpty()) {
            return false;
        }
        OffsetDateTime expiresAt = secrets.previousExpiresAt();
        return expiresAt != null && OffsetDateTime.now().isBefore(expiresAt);
    }
}
