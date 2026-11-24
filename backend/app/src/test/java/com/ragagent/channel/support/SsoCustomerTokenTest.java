package com.ragagent.channel.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

/**
 * 客户身份令牌的校验面：密钥轮换窗口、时间窗、篡改与畸形输入。
 *
 * <p>验签入口是解密后的 {@link SsoCustomerToken.SecretView}（渠道实体里是密文，
 * 解密由 {@code EmbedSecretCodec} 负责）；旧密钥没有明确到期时刻即不可用。</p>
 */
class SsoCustomerTokenTest {

    private static final String CURRENT = "es_current";
    private static final String PREVIOUS = "es_previous";

    private SsoCustomerToken.SecretView view(String current, String previous, OffsetDateTime prevExpiresAt) {
        return new SsoCustomerToken.SecretView("ch-1", current, previous, prevExpiresAt);
    }

    private String payload(long iat) {
        return "{\"sub\":\"u-1\",\"name\":\"Alice\",\"iat\":" + iat + "}";
    }

    @Test
    void verifiesTokenSignedWithCurrentSecret() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(CURRENT, "ch-1", payload(now));

        var result = SsoCustomerToken.verify(view(CURRENT, null, null), token);

        assertTrue(result.isPresent());
        assertEquals("u-1", result.get().subject());
        assertEquals("Alice", result.get().displayName());
    }

    @Test
    void acceptsTokenSignedWithPreviousSecretDuringRotation() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(PREVIOUS, "ch-1", payload(now));

        assertTrue(SsoCustomerToken
                .verify(view(CURRENT, PREVIOUS, OffsetDateTime.now().plusHours(1)), token).isPresent());
    }

    @Test
    void rejectsPreviousSecretWithoutExpiry() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(PREVIOUS, "ch-1", payload(now));

        assertTrue(SsoCustomerToken.verify(view(CURRENT, PREVIOUS, null), token).isEmpty());
    }

    @Test
    void rejectsPreviousSecretAfterItsGraceWindow() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(PREVIOUS, "ch-1", payload(now));

        assertTrue(SsoCustomerToken
                .verify(view(CURRENT, PREVIOUS, OffsetDateTime.now().minusMinutes(1)), token).isEmpty());
    }

    @Test
    void acceptsPreviousSecretBeforeItsGraceWindow() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(PREVIOUS, "ch-1", payload(now));

        assertTrue(SsoCustomerToken
                .verify(view(CURRENT, PREVIOUS, OffsetDateTime.now().plusHours(1)), token).isPresent());
    }

    @Test
    void revokedPreviousSecretIsRejectedImmediately() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(PREVIOUS, "ch-1", payload(now));

        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null), token).isEmpty());
    }

    @Test
    void rejectsTokenSignedWithUnknownSecret() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign("es_other", "ch-1", payload(now));

        assertTrue(SsoCustomerToken
                .verify(view(CURRENT, PREVIOUS, OffsetDateTime.now().plusHours(1)), token).isEmpty());
    }

    @Test
    void rejectsTokenForAnotherChannel() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(CURRENT, "ch-2", payload(now));

        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null), token).isEmpty());
    }

    @Test
    void rejectsExpiredOrFutureToken() {
        long stale = Instant.now().getEpochSecond() - SsoCustomerToken.MAX_AGE_SECONDS - 5;
        long future = Instant.now().getEpochSecond() + SsoCustomerToken.MAX_AGE_SECONDS + 5;

        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null),
                SsoCustomerToken.sign(CURRENT, "ch-1", payload(stale))).isEmpty());
        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null),
                SsoCustomerToken.sign(CURRENT, "ch-1", payload(future))).isEmpty());
    }

    @Test
    void rejectsTamperedPayloadAndMalformedInput() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(CURRENT, "ch-1", payload(now));
        int dot = token.indexOf('.');
        String tampered = token.substring(0, dot) + "x" + token.substring(dot);

        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null), tampered).isEmpty());
        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null), "no-separator").isEmpty());
        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null), "").isEmpty());
        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null), null).isEmpty());
    }

    @Test
    void rejectsPayloadWithoutSubject() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(CURRENT, "ch-1", "{\"iat\":" + now + "}");

        assertTrue(SsoCustomerToken.verify(view(CURRENT, null, null), token).isEmpty());
    }
}
