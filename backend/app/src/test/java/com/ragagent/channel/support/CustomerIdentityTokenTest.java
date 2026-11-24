package com.ragagent.channel.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.channel.support.CustomerIdentityToken.Payload;
import com.ragagent.channel.support.CustomerIdentityToken.Rejection;
import com.ragagent.channel.support.CustomerIdentityToken.SecretView;
import com.ragagent.channel.support.CustomerIdentityToken.Verification;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/**
 * 客户身份断言（标准 JWS / HS256）的校验面：逐条钉住方案 §4.3 表格的每一行。
 */
class CustomerIdentityTokenTest {

    private static final String CURRENT = "es_current-0123456789abcdef0123456789abcdef";
    private static final String PREVIOUS = "es_previous-0123456789abcdef0123456789abcd";
    private static final String CHANNEL = "ch-1";
    private static final long NOW = Instant.now().getEpochSecond();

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
        // aud 是集合：只带错误渠道，避免"第一个 aud 恰好匹配"的假通过
        SecretKey key = key(CURRENT);
        io.jsonwebtoken.JwtBuilder b = io.jsonwebtoken.Jwts.builder();
        b.audience().add("ch-other").and();
        b.subject("u-1");
        b.issuedAt(Date.from(Instant.ofEpochSecond(NOW)));
        b.expiration(Date.from(Instant.ofEpochSecond(NOW + 300)));
        b.signWith(key, io.jsonwebtoken.Jwts.SIG.HS256);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), b.compact()),
                Rejection.wrong_channel);
    }

    @Test
    void rejectsExpiredToken() {
        io.jsonwebtoken.JwtBuilder b = builderWithBaseClaims(CURRENT);
        b.issuedAt(Date.from(Instant.ofEpochSecond(NOW - 400)))
                .expiration(Date.from(Instant.ofEpochSecond(NOW - 10)));
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), b.compact()),
                Rejection.expired);
    }

    @Test
    void rejectsLifetimeBeyondFiveMinutes() {
        io.jsonwebtoken.JwtBuilder b = builderWithBaseClaims(CURRENT);
        b.issuedAt(Date.from(Instant.ofEpochSecond(NOW)))
                .expiration(Date.from(Instant.ofEpochSecond(NOW + 400)));
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), b.compact()),
                Rejection.lifetime_too_long);
    }

    @Test
    void rejectsIssuedTooFarInFuture() {
        io.jsonwebtoken.JwtBuilder b = builderWithBaseClaims(CURRENT);
        b.issuedAt(Date.from(Instant.ofEpochSecond(NOW + 120)))
                .expiration(Date.from(Instant.ofEpochSecond(NOW + 400)));
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), b.compact()),
                Rejection.not_yet_valid);
    }

    @Test
    void rejectsMissingIatAsMalformed() {
        io.jsonwebtoken.JwtBuilder b = builderWithBaseClaims(CURRENT);
        b.issuedAt((Date) null);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), b.compact()),
                Rejection.malformed);
    }

    @Test
    void rejectsBlankOversizedOrControlCharSubjects() {
        assertThat(CustomerIdentityToken.verify(view(CURRENT, null, null),
                signWithSubject("   ")).rejection()).isEqualTo(Rejection.invalid_subject);
        assertThat(CustomerIdentityToken.verify(view(CURRENT, null, null),
                signWithSubject("u".repeat(129))).rejection()).isEqualTo(Rejection.invalid_subject);
        assertThat(CustomerIdentityToken.verify(view(CURRENT, null, null),
                signWithSubject("u\u00001")).rejection()).isEqualTo(Rejection.invalid_subject);
        assertThat(CustomerIdentityToken.verify(view(CURRENT, null, null),
                signWithSubject("")).rejection()).isEqualTo(Rejection.invalid_subject);
    }

    @Test
    void ignoresOversizedNameAndNonHttpPicture() {
        io.jsonwebtoken.JwtBuilder b = builderWithBaseClaims(CURRENT);
        b.claim("name", "n".repeat(300)).claim("picture", "javascript:alert(1)");
        Verification v = CustomerIdentityToken.verify(view(CURRENT, null, null), b.compact());

        assertThat(v.rejection()).isNull();
        assertThat(v.payload().displayName()).isEmpty();
        assertThat(v.payload().avatar()).isEmpty();
    }

    @Test
    void keepsHttpPictureWithinLimit() {
        io.jsonwebtoken.JwtBuilder b = builderWithBaseClaims(CURRENT);
        b.claim("picture", "https://host.example/a.png");
        Verification v = CustomerIdentityToken.verify(view(CURRENT, null, null), b.compact());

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
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), token.substring(0, token.length() - 2)),
                Rejection.bad_signature);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), "not-a-jwt"),
                Rejection.malformed);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), ""), Rejection.malformed);
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), null), Rejection.malformed);
    }

    @Test
    void rejectsSignatureFromUnknownKey() {
        assertRejected(CustomerIdentityToken.verify(view(CURRENT, null, null), validToken("es_other-0123456789abcdef0123456789abcdef")),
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

    private SecretKey key(String secret) {
        return new SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");
    }

    private io.jsonwebtoken.JwtBuilder builderWithBaseClaims(String secret) {
        SecretKey key = key(secret);
        io.jsonwebtoken.JwtBuilder b = io.jsonwebtoken.Jwts.builder();
        b.audience().add(CHANNEL).and();
        b.subject("u-1");
        b.issuedAt(Date.from(Instant.ofEpochSecond(NOW)));
        b.expiration(Date.from(Instant.ofEpochSecond(NOW + 300)));
        b.signWith(key, io.jsonwebtoken.Jwts.SIG.HS256);
        return b;
    }

    private String signWithSubject(String subject) {
        SecretKey key = key(CURRENT);
        io.jsonwebtoken.JwtBuilder b = io.jsonwebtoken.Jwts.builder();
        b.audience().add(CHANNEL).and();
        b.subject(subject);
        b.issuedAt(Date.from(Instant.ofEpochSecond(NOW)));
        b.expiration(Date.from(Instant.ofEpochSecond(NOW + 300)));
        b.signWith(key, io.jsonwebtoken.Jwts.SIG.HS256);
        return b.compact();
    }

}
