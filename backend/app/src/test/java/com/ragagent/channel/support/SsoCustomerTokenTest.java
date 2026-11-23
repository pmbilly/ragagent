package com.ragagent.channel.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.channel.domain.EmbedChannelEntity;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * 客户身份令牌的校验面：密钥轮换窗口、时间窗、篡改与畸形输入。
 */
class SsoCustomerTokenTest {

    private static final String CURRENT = "es_current";
    private static final String PREVIOUS = "es_previous";

    private EmbedChannelEntity channel(String current, String previous) {
        EmbedChannelEntity ch = new EmbedChannelEntity();
        ch.setId("ch-1");
        ch.setSsoSecret(current);
        ch.setSsoSecretPrev(previous);
        return ch;
    }

    private String payload(long iat) {
        return "{\"sub\":\"u-1\",\"name\":\"Alice\",\"iat\":" + iat + "}";
    }

    @Test
    void verifiesTokenSignedWithCurrentSecret() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(CURRENT, "ch-1", payload(now));

        var result = SsoCustomerToken.verify(channel(CURRENT, null), token);

        assertTrue(result.isPresent());
        assertEquals("u-1", result.get().subject());
        assertEquals("Alice", result.get().displayName());
    }

    @Test
    void acceptsTokenSignedWithPreviousSecretDuringRotation() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(PREVIOUS, "ch-1", payload(now));

        assertTrue(SsoCustomerToken.verify(channel(CURRENT, PREVIOUS), token).isPresent());
    }

    @Test
    void rejectsTokenSignedWithUnknownSecret() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign("es_other", "ch-1", payload(now));

        assertTrue(SsoCustomerToken.verify(channel(CURRENT, PREVIOUS), token).isEmpty());
    }

    @Test
    void rejectsTokenForAnotherChannel() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(CURRENT, "ch-2", payload(now));

        assertTrue(SsoCustomerToken.verify(channel(CURRENT, null), token).isEmpty());
    }

    @Test
    void rejectsExpiredOrFutureToken() {
        long stale = Instant.now().getEpochSecond() - SsoCustomerToken.MAX_AGE_SECONDS - 5;
        long future = Instant.now().getEpochSecond() + SsoCustomerToken.MAX_AGE_SECONDS + 5;

        assertTrue(SsoCustomerToken.verify(channel(CURRENT, null),
                SsoCustomerToken.sign(CURRENT, "ch-1", payload(stale))).isEmpty());
        assertTrue(SsoCustomerToken.verify(channel(CURRENT, null),
                SsoCustomerToken.sign(CURRENT, "ch-1", payload(future))).isEmpty());
    }

    @Test
    void rejectsTamperedPayloadAndMalformedInput() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(CURRENT, "ch-1", payload(now));
        int dot = token.indexOf('.');
        String tampered = token.substring(0, dot) + "x" + token.substring(dot);

        assertTrue(SsoCustomerToken.verify(channel(CURRENT, null), tampered).isEmpty());
        assertTrue(SsoCustomerToken.verify(channel(CURRENT, null), "no-separator").isEmpty());
        assertTrue(SsoCustomerToken.verify(channel(CURRENT, null), "").isEmpty());
        assertTrue(SsoCustomerToken.verify(channel(CURRENT, null), null).isEmpty());
    }

    @Test
    void rejectsPayloadWithoutSubject() {
        long now = Instant.now().getEpochSecond();
        String token = SsoCustomerToken.sign(CURRENT, "ch-1", "{\"iat\":" + now + "}");

        assertTrue(SsoCustomerToken.verify(channel(CURRENT, null), token).isEmpty());
    }
}
