package com.ragagent.customer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.framework.security.CryptoService;
import com.ragagent.framework.security.IdentityCryptoProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 身份标识的归一化 / HMAC / AES-GCM 口径：等价类同哈希、跨国不撞、密文随机且可还原。
 */
class PassportIdentityCodecTest {

    private static final String AES_KEY = "0123456789abcdef0123456789abcdef";
    private static final String HMAC_KEY = "test-identity-hmac-key-0123456789abcdef";

    private String previousAesKey;
    private PassportIdentityCodec codec;

    @BeforeEach
    void setUp() {
        previousAesKey = CryptoService.rawAesKey();
        CryptoService.installAesKey(AES_KEY);
        codec = new PassportIdentityCodec(new IdentityCryptoProperties(HMAC_KEY, false),
                new CryptoService());
    }

    @AfterEach
    void tearDown() {
        CryptoService.installAesKey(previousAesKey);
    }

    @Test
    void phoneNormalizationDropsSeparatorsOnly() {
        assertThat(PassportIdentityCodec.normalizePhone("138 0013-8000")).isEqualTo("13800138000");
        assertThat(PassportIdentityCodec.normalizePhone("(138)0013 8000")).isEqualTo("13800138000");
        assertThat(PassportIdentityCodec.normalizePhone("+8613800138000")).isEqualTo("8613800138000");
        assertThat(PassportIdentityCodec.normalizePhone("138-0013-abc")).isEmpty();
        assertThat(PassportIdentityCodec.normalizePhone("")).isEmpty();
        assertThat(PassportIdentityCodec.normalizePhone(null)).isEmpty();
    }

    @Test
    void countryCodeIsDigitsOneToEight() {
        assertThat(PassportIdentityCodec.normalizeCountryCode("+86")).isEqualTo("86");
        assertThat(PassportIdentityCodec.normalizeCountryCode("852")).isEqualTo("852");
        assertThat(PassportIdentityCodec.normalizeCountryCode("abc")).isEmpty();
        assertThat(PassportIdentityCodec.normalizeCountryCode("123456789")).isEmpty();
        assertThat(PassportIdentityCodec.normalizeCountryCode("")).isEmpty();
    }

    @Test
    void equivalentFormsShareHash() {
        String a = codec.hash("phone", "86", "13800138000");
        String b = codec.hash("phone", "86", PassportIdentityCodec.normalizePhone("138 0013-8000"));
        assertThat(a).isEqualTo(b).hasSize(64);
    }

    @Test
    void crossCountryNumbersDoNotCollide() {
        assertThat(codec.hash("phone", "86", "13800138000"))
                .isNotEqualTo(codec.hash("phone", "1", "13800138000"));
    }

    @Test
    void emailNormalizationIsTrimAndLowercase() {
        assertThat(PassportIdentityCodec.normalizeEmail("  Alice@Example.COM "))
                .isEqualTo("alice@example.com");
        assertThat(codec.hash("email", "", "alice@example.com"))
                .isEqualTo(codec.hash("email", "", "Alice@Example.com"));
    }

    @Test
    void encryptionRoundTripsWithRandomCiphertexts() {
        String first = codec.encrypt("13800138000");
        String second = codec.encrypt("13800138000");
        assertThat(first).startsWith(PassportIdentityCodec.PID_ENC_PREFIX);
        assertThat(second).isNotEqualTo(first);
        assertThat(codec.decrypt(first)).isEqualTo("13800138000");
        assertThat(codec.decrypt(second)).isEqualTo("13800138000");
    }

    @Test
    void missingKeyWithoutGuardFallsBackToProcessKey() {
        PassportIdentityCodec generated = new PassportIdentityCodec(
                new IdentityCryptoProperties("", false), new CryptoService());
        assertThat(generated.hash("host_sso", "", "u-1")).hasSize(64);
    }

    @Test
    void missingKeyWithGuardFailsFast() {
        assertThatThrownBy(() -> new PassportIdentityCodec(
                new IdentityCryptoProperties("", true), new CryptoService()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RAGAGENT_IDENTITY_HMAC_KEY");
    }
}
