package com.ragagent.channel.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.channel.support.CustomerIdentityToken.Payload;
import com.ragagent.channel.support.CustomerIdentityToken.Rejection;
import com.ragagent.channel.support.CustomerIdentityToken.SecretView;
import com.ragagent.channel.support.CustomerIdentityToken.Verification;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.function.Consumer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/**
 * 客户身份断言（标准 JWS / HS256）的校验面：逐条钉住方案 §4.3 表格的每一行。
 *
 * <p>自定义 claim 的令牌由本测试**独立**按 JWS 规范手工签名（不复用生产 codec），
 * 以证明宿主用任何 JWT 库签出的标准 JWS 都能被接受。</p>
 */
class CustomerIdentityTokenTest {

    private static final String CURRENT = "es_current-0123456789abcdef0123456789abcdef";
    private static final String PREVIOUS = "es_previous-0123456789abcdef0123456789abcd";
    private static final String CHANNEL = "ch-1";
    private static final long NOW = Instant.now().getEpochSecond();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SecretView view(String current, String previous, OffsetDateTime prevExpiresAt) {
        return new SecretView(CHANNEL, current, previous, prevExpiresAt);
    }

    /** 用参考实现签一张默认合法断言（aud/sub/iat/exp/name）。 */
    private static String validToken(String secret) {
        return CustomerIdentityToken.sign(secret, CHANNEL, "u-1", "Alice", 300);
    }

    private static void assertRejected(Verification v, Rejection expected) {
        assertThat(v.rejection()).isEqualTo(expected);
        assertThat(v.payload()).isNull();
    }

    @Test
    void acceptsValidTokenAndCarriesDisplayClaims() {
        Verification v = CustomerIdentityToken.verify(view(CURRENT, null, null), validToken(CURRENT));

        assertThat(v.rejection()).isNull();
        Payload payload = v.payload();
        assertThat(payload).isNotNull();
        assertThat(payload.subject()).isEqualTo("u-1");
        assertThat(payload.displayName()).isEqualTo("Alice");
        assertThat(payload.avatar()).isEmpty();
    }

    @Test
    void rejectsWrongAudienceAsWrongChannel() {
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null),
                standardToken(CURRENT, claims -> {
                    claims.putArray("aud").add("ch-other");
                })), Rejection.wrong_channel);
    }

    @Test
    void rejectsExpiredToken() {
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null),
                standardToken(CURRENT, claims -> {
                    claims.put("iat", NOW - 400);
                    claims.put("exp", NOW - 10);
                })), Rejection.expired);
    }

    @Test
    void rejectsLifetimeBeyondFiveMinutes() {
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null),
                standardToken(CURRENT, claims -> claims.put("exp", NOW + 400))),
                Rejection.lifetime_too_long);
    }

    @Test
    void rejectsIssuedTooFarInFuture() {
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null),
                standardToken(CURRENT, claims -> {
                    claims.put("iat", NOW + 120);
                    claims.put("exp", NOW + 400);
                })), Rejection.not_yet_valid);
    }

    @Test
    void rejectsMissingIatAsMalformed() {
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null),
                standardToken(CURRENT, claims -> claims.remove("iat"))),
                Rejection.malformed);
    }

    @Test
    void rejectsBlankOversizedOrControlCharSubjects() {
        for (String subject : new String[]{"   ", "u".repeat(129), "u\u00001", ""}) {
            assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null),
                    standardToken(CURRENT, claims -> claims.put("sub", subject))),
                    Rejection.invalid_subject);
        }
    }

    @Test
    void ignoresOversizedNameAndNonHttpPicture() {
        Verification v = CustomerIdentityToken.verify(view(CURRENT, null, null),
                standardToken(CURRENT, claims -> {
                    claims.put("name", "n".repeat(300));
                    claims.put("picture", "javascript:alert(1)");
                }));

        assertThat(v.rejection()).isNull();
        assertThat(v.payload().displayName()).isEmpty();
        assertThat(v.payload().avatar()).isEmpty();
    }

    @Test
    void keepsHttpPictureWithinLimit() {
        Verification v = CustomerIdentityToken.verify(view(CURRENT, null, null),
                standardToken(CURRENT, claims ->
                        claims.put("picture", "https://host.example/a.png")));

        assertThat(v.rejection()).isNull();
        assertThat(v.payload().avatar()).isEqualTo("https://host.example/a.png");
    }

    @Test
    void acceptsPreviousSecretInsideItsGraceWindow() {
        Verification v = CustomerIdentityToken.verify(
                view(CURRENT, PREVIOUS, OffsetDateTime.now().plusHours(1)),
                validToken(PREVIOUS));
        assertThat(v.rejection()).isNull();
        assertThat(v.payload().subject()).isEqualTo("u-1");
    }

    @Test
    void rejectsPreviousSecretWithoutExpiryOrOutsideWindow() {
        assertThat(CustomerIdentityToken.verify(view(CURRENT, PREVIOUS, null), validToken(PREVIOUS))
                .rejection()).isEqualTo(Rejection.bad_signature);
        assertThat(CustomerIdentityToken.verify(
                view(CURRENT, PREVIOUS, OffsetDateTime.now().minusMinutes(1)), validToken(PREVIOUS))
                .rejection()).isEqualTo(Rejection.bad_signature);
    }

    @Test
    void rejectsTamperedAndGarbageInput() {
        String token = validToken(CURRENT);
        String[] parts = token.split("\\.");
        char first = parts[2].charAt(0);
        parts[2] = (first == 'A' ? 'B' : 'A') + parts[2].substring(1);
        String tampered = String.join(".", parts);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), tampered),
                Rejection.bad_signature);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), "not-a-jwt"),
                Rejection.malformed);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), ""), Rejection.malformed);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), null), Rejection.malformed);
    }

    @Test
    void rejectsSignatureFromUnknownKey() {
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null),
                validToken("es_other-0123456789abcdef0123456789abcdef")),
                Rejection.bad_signature);
    }

    @Test
    void referenceSignRoundTripsThroughVerification() {
        String token = CustomerIdentityToken.sign(CURRENT, CHANNEL, "host-user-9", "宿主名", 300);
        Verification v = CustomerIdentityToken.verify(view(CURRENT, null, null), token);

        assertThat(v.rejection()).isNull();
        assertThat(v.payload().subject()).isEqualTo("host-user-9");
        assertThat(v.payload().displayName()).isEqualTo("宿主名");
    }

    // ── 独立标准 JWS 签名（测试侧，不复用生产 codec） ─────────────────────

    private static String standardToken(String secret, Consumer<ObjectNode> customizer) {
        ObjectNode claims = MAPPER.createObjectNode();
        claims.putArray("aud").add(CHANNEL);
        claims.put("sub", "u-1");
        claims.put("iat", NOW);
        claims.put("exp", NOW + 300);
        customizer.accept(claims);
        return signJws(secret, claims);
    }

    private static String signJws(String secret, JsonNode claims) {
        ObjectNode header = MAPPER.createObjectNode().put("alg", "HS256");
        String signingInput = b64(write(header)) + "." + b64(write(claims));
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return signingInput + "." + b64(mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException("test JWS signer failed", e);
        }
    }

    private static byte[] write(JsonNode node) {
        try {
            return MAPPER.writeValueAsBytes(node);
        } catch (Exception e) {
            throw new IllegalStateException("test JWS serialization failed", e);
        }
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
