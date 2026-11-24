package com.ragagent.channel.support;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.PrematureJwtException;
import io.jsonwebtoken.security.SignatureException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * 宿主后端签发的客户身份断言：**标准 JWS（HS256）**，宿主用任何 JWT 库都能签。
 *
 * <h2>断言契约（签发方视角）</h2>
 * <ul>
 *   <li>{@code aud} = 渠道 id（必填，逐字等于 {@code embed_channels.id}）；</li>
 *   <li>{@code sub} = 宿主域内稳定用户 id（必填，1–128 字符，无控制字符）；</li>
 *   <li>{@code iat}/{@code exp} 必填：{@code exp} 未过期，且 {@code exp - iat ≤ 300} 秒，
 *       {@code iat} 最多比当前时间晚 60 秒（时钟偏差容忍）；</li>
 *   <li>{@code iss} 可选（宿主自定义）；{@code jti} 不校验（断言不进浏览器，无需防重放）；</li>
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
 * <p>{@link #sign} 是宿主侧实现的参考形态（服务端测试、控制台示例与文档共用同一式）。</p>
 */
public final class CustomerIdentityToken {

    /** 断言寿命上限（秒）：exp − iat 超过即拒绝。 */
    public static final int MAX_LIFETIME_SECONDS = 300;

    /** iat 允许超前当前时间的秒数（时钟偏差容忍）。 */
    public static final int MAX_CLOCK_SKEW_SECONDS = 60;

    private static final int MAX_SUBJECT_LENGTH = 128;
    private static final int MAX_NAME_LENGTH = 255;
    private static final int MAX_PICTURE_LENGTH = 500;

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

    /** 断言载荷：宿主用户 id 与可选展示信息（忽略型 claim 不合法时为空串）。 */
    public record Payload(String subject, String displayName, String avatar) {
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
        JwtBuilder builder = Jwts.builder()
                .audience().add(channelId).and()
                .subject(subject)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttlSeconds)));
        if (displayName != null && !displayName.isEmpty()) {
            builder.claim("name", displayName);
        }
        return builder.signWith(hmacKey(secret), Jwts.SIG.HS256).compact();
    }

    /**
     * 校验断言：当前密钥与到期窗口内的上一把都接受；失败返回带原因码的 {@link Verification}。
     */
    public static Verification verify(SecretView secrets, String token) {
        if (secrets == null || token == null || token.trim().isEmpty()) {
            return Verification.reject(Rejection.malformed);
        }
        // ① 签名/结构：先当前密钥，再到期窗口内的上一把
        Claims claims;
        if (secrets.current().isEmpty()) {
            return Verification.reject(Rejection.bad_signature);
        }
        Parsed parsed = parseWith(secrets.current(), token);
        if (!parsed.ok() && prevSecretUsable(secrets)) {
            parsed = parseWith(secrets.previous(), token);
        }
        if (!parsed.ok()) {
            return Verification.reject(parsed.rejection);
        }
        claims = parsed.claims;
        // ② aud：逐字等于渠道 id
        String audience = claims.getAudience() == null ? "" : claims.getAudience().stream().findFirst().orElse("");
        if (!secrets.channelId().equals(audience)) {
            return Verification.reject(Rejection.wrong_channel);
        }
        // ③ iat：必填，超前不超过时钟偏差容忍
        Date issuedAt = claims.getIssuedAt();
        if (issuedAt == null) {
            return Verification.reject(Rejection.malformed);
        }
        long iat = issuedAt.toInstant().getEpochSecond();
        if (iat > Instant.now().getEpochSecond() + MAX_CLOCK_SKEW_SECONDS) {
            return Verification.reject(Rejection.not_yet_valid);
        }
        // ④ 寿命：exp − iat ≤ 上限（exp 未过期已由解析器保证）
        Date expiration = claims.getExpiration();
        if (expiration == null || expiration.toInstant().getEpochSecond() - iat > MAX_LIFETIME_SECONDS) {
            return Verification.reject(Rejection.lifetime_too_long);
        }
        // ⑤ sub：非空白、≤128、无控制字符
        String subject = claims.getSubject() == null ? "" : claims.getSubject().trim();
        if (subject.isEmpty() || subject.length() > MAX_SUBJECT_LENGTH || hasControlChars(subject)) {
            return Verification.reject(Rejection.invalid_subject);
        }
        return Verification.of(new Payload(subject, displayName(claims), avatar(claims)));
    }

    private static String displayName(Claims claims) {
        String name = str(claims.get("name"));
        return name.length() <= MAX_NAME_LENGTH ? name : "";
    }

    private static String avatar(Claims claims) {
        String picture = str(claims.get("picture"));
        boolean http = picture.startsWith("http://") || picture.startsWith("https://");
        return http && picture.length() <= MAX_PICTURE_LENGTH ? picture : "";
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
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

    /** 用一把密钥解析：签名/结构/时间合规性问题折叠成（ok=false, 原因码）。 */
    private static Parsed parseWith(String secret, String token) {
        try {
            return new Parsed(Jwts.parser().verifyWith(hmacKey(secret)).build()
                    .parseSignedClaims(token).getPayload(), null);
        } catch (ExpiredJwtException e) {
            return new Parsed(null, Rejection.expired);
        } catch (PrematureJwtException e) {
            return new Parsed(null, Rejection.not_yet_valid);
        } catch (SignatureException e) {
            return new Parsed(null, Rejection.bad_signature);
        } catch (MalformedJwtException e) {
            return new Parsed(null, Rejection.malformed);
        } catch (RuntimeException e) {
            // 其余（压缩/反序列化/空串等）一律按畸形处理——宿主接入缺陷不该给出更细的信号
            return new Parsed(null, Rejection.malformed);
        }
    }

    private record Parsed(Claims claims, Rejection rejection) {

        boolean ok() {
            return claims != null;
        }
    }

    /** 密钥串原样按 UTF-8 取字节（不做 base64 解码——文档与示例同口径）。 */
    private static SecretKey hmacKey(String secret) {
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

}
