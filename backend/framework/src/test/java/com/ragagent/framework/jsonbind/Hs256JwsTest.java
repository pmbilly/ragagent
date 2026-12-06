package com.ragagent.framework.jsonbind;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * HS256 JWS 的结构/签名/时间窗校验。{@code exp} 必填：不设过期时间的断言不再放行。
 */
class Hs256JwsTest {

    private static final String SECRET = "test-secret";
    private static final long NOW = Instant.now().getEpochSecond();

    private static ObjectNode claims() {
        ObjectNode claims = JsonNodeFactory.instance.objectNode();
        claims.put("sub", "alice");
        return claims;
    }

    @Test
    @DisplayName("签名后可校验，claims 原样返回")
    void roundTrip() {
        ObjectNode claims = claims();
        claims.put("exp", NOW + 300);

        Hs256Jws.Result result = Hs256Jws.verify(SECRET, Hs256Jws.sign(SECRET, claims));

        assertThat(result.ok()).isTrue();
        assertThat(result.claims().path("sub").asText()).isEqualTo("alice");
    }

    @Test
    @DisplayName("exp 缺失按结构不合法拒绝")
    void rejectsMissingExp() {
        assertThat(Hs256Jws.verify(SECRET, Hs256Jws.sign(SECRET, claims())).failure())
                .isEqualTo(Hs256Jws.Failure.malformed);
    }

    @Test
    @DisplayName("exp 非数值按结构不合法拒绝")
    void rejectsNonNumericExp() {
        ObjectNode claims = claims();
        claims.put("exp", "tomorrow");

        assertThat(Hs256Jws.verify(SECRET, Hs256Jws.sign(SECRET, claims)).failure())
                .isEqualTo(Hs256Jws.Failure.malformed);
    }

    @Test
    @DisplayName("exp 已过返回 expired")
    void rejectsExpired() {
        ObjectNode claims = claims();
        claims.put("exp", NOW - 10);

        assertThat(Hs256Jws.verify(SECRET, Hs256Jws.sign(SECRET, claims)).failure())
                .isEqualTo(Hs256Jws.Failure.expired);
    }

    @Test
    @DisplayName("nbf 在未来返回 not_yet_valid")
    void rejectsNotYetValid() {
        ObjectNode claims = claims();
        claims.put("exp", NOW + 300);
        claims.put("nbf", NOW + 60);

        assertThat(Hs256Jws.verify(SECRET, Hs256Jws.sign(SECRET, claims)).failure())
                .isEqualTo(Hs256Jws.Failure.not_yet_valid);
    }

    @Test
    @DisplayName("篡改载荷后签名不匹配")
    void rejectsTamperedPayload() {
        ObjectNode claims = claims();
        claims.put("exp", NOW + 300);
        String[] parts = Hs256Jws.sign(SECRET, claims).split("\\.");

        String tampered = parts[0] + "."
                + base64Url("{\"sub\":\"bob\",\"exp\":" + (NOW + 300) + "}") + "."
                + parts[2];

        assertThat(Hs256Jws.verify(SECRET, tampered).failure())
                .isEqualTo(Hs256Jws.Failure.bad_signature);
    }

    @Test
    @DisplayName("header.alg 非 HS256 拒绝")
    void rejectsOtherAlg() {
        String header = base64Url("{\"alg\":\"none\"}");
        String payload = base64Url("{\"sub\":\"alice\",\"exp\":" + (NOW + 300) + "}");

        assertThat(Hs256Jws.verify(SECRET, header + "." + payload + ".x").failure())
                .isEqualTo(Hs256Jws.Failure.malformed);
    }

    private static String base64Url(String json) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
