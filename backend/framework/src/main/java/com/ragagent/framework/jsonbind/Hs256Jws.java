package com.ragagent.framework.jsonbind;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 标准 JWS（HS256）的极小编解码：header/payload 为 base64url(JSON)、签名段为
 * base64url(HMAC-SHA256(header.payload))。
 *
 * <p><b>为什么不用通用 JWT 库</b>：外部契约要求接受任意长度 HMAC 密钥，而常见
 * JWT 库对 HS256 强制密钥 ≥ 256 bit；本类只服务这一条固定算法链，不做算法协商
 * （header.alg 非 HS256 一律拒绝），因此不存在 alg confusion 面。</p>
 *
 * <p><b>序列化</b>：用 {@link JsonMappers#plain()}——仓内 {@code JsonMappers.lenient()}
 * 会把 Long 按 ID 形态转字符串，而 JWT 的 exp/iat/nbf 必须是数字。</p>
 */
public final class Hs256Jws {

    private static final ObjectMapper MAPPER = JsonMappers.plain();

    private Hs256Jws() {
    }

    /** 校验失败分类。 */
    public enum Failure {
        /** 段数/JSON/header.alg/签名段编码不合法，或 exp 缺失/非数值。 */
        malformed,
        /** 结构合法但签名不匹配。 */
        bad_signature,
        /** exp 已过。 */
        expired,
        /** nbf 在未来。 */
        not_yet_valid
    }

    /** 校验结果：claims 与 failure 恰有一个非空。 */
    public record Result(ObjectNode claims, Failure failure) {

        public boolean ok() {
            return claims != null;
        }

        static Result of(ObjectNode claims) {
            return new Result(claims, null);
        }

        static Result reject(Failure failure) {
            return new Result(null, failure);
        }
    }

    /** 用给定密钥签一段 JWS（header 固定 {@code {"alg":"HS256"}}）。 */
    public static String sign(String secret, ObjectNode claims) {
        if (secret == null || secret.isEmpty()) {
            throw new IllegalArgumentException("jws secret is required");
        }
        ObjectNode header = MAPPER.createObjectNode().put("alg", "HS256");
        String signingInput = base64Url(serialize(header)) + "." + base64Url(serialize(claims));
        byte[] signature = hmac(secret, signingInput);
        return signingInput + "." + base64Url(signature);
    }

    /**
     * 校验结构/签名/时间窗。{@code exp} 必填且必须为数值；{@code nbf} 可选，存在则校验。
     */
    public static Result verify(String secret, String token) {
        if (secret == null || secret.isEmpty() || token == null || token.isEmpty()) {
            return Result.reject(Failure.malformed);
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            return Result.reject(Failure.malformed);
        }
        JsonNode header = parse(decode(parts[0]));
        ObjectNode claims = asObject(parse(decode(parts[1])));
        if (header == null || claims == null || !header.isObject()
                || !"HS256".equals(header.path("alg").asText(""))) {
            return Result.reject(Failure.malformed);
        }
        byte[] provided = decode(parts[2]);
        if (provided == null) {
            return Result.reject(Failure.malformed);
        }
        byte[] expected = hmac(secret, parts[0] + "." + parts[1]);
        if (!MessageDigest.isEqual(expected, provided)) {
            return Result.reject(Failure.bad_signature);
        }

        long now = Instant.now().getEpochSecond();
        JsonNode exp = claims.get("exp");
        if (exp == null || !exp.canConvertToLong()) {
            return Result.reject(Failure.malformed);
        }
        if (now >= exp.asLong()) {
            return Result.reject(Failure.expired);
        }
        JsonNode nbf = claims.get("nbf");
        if (nbf != null && nbf.canConvertToLong() && now < nbf.asLong()) {
            return Result.reject(Failure.not_yet_valid);
        }
        return Result.of(claims);
    }

    private static byte[] serialize(JsonNode node) {
        try {
            return MAPPER.writeValueAsBytes(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("jws json serialization failed", e);
        }
    }

    private static JsonNode parse(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        try {
            return MAPPER.readTree(bytes);
        } catch (Exception e) {
            return null;
        }
    }

    private static ObjectNode asObject(JsonNode node) {
        return node != null && node.isObject() ? (ObjectNode) node : null;
    }

    private static byte[] hmac(String secret, String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.US_ASCII));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] decode(String value) {
        try {
            return Base64.getUrlDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
