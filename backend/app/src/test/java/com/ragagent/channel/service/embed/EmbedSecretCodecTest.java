package com.ragagent.channel.service.embed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.framework.security.CryptoService;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * embed 渠道密钥列的加解密口径：加密落库、严格解密、宽容验签视图。
 */
class EmbedSecretCodecTest {

    /** 恰 32 字节的测试密钥（CryptoService 要求）。 */
    private static final String KEY = "0123456789abcdef0123456789abcdef";

    private final EmbedSecretCodec codec = new EmbedSecretCodec(new CryptoService());
    private String savedKey;

    @BeforeEach
    void saveKey() {
        savedKey = CryptoService.rawAesKey();
    }

    @AfterEach
    void restoreKey() {
        CryptoService.installAesKey(savedKey);
    }

    private EmbedChannelEntity channel(String current, String previous) {
        EmbedChannelEntity ch = new EmbedChannelEntity();
        ch.setId("ch-1");
        ch.setSsoSecret(current);
        ch.setSsoSecretPrev(previous);
        ch.setSsoSecretPrevExpiresAt(OffsetDateTime.now().plusHours(1));
        return ch;
    }

    @Test
    void encryptsUnderConfiguredKeyAndRoundTrips() {
        CryptoService.installAesKey(KEY);

        String stored = codec.encryptForStorage("es_live");

        assertThat(stored).startsWith("enc:v1:").isNotEqualTo("es_live");
        assertThat(codec.decryptStrict(stored, "sso_secret")).isEqualTo("es_live");
    }

    @Test
    void encryptionIsIdempotentForCiphertext() {
        CryptoService.installAesKey(KEY);

        String once = codec.encryptForStorage("es_live");

        assertThat(codec.encryptForStorage(once)).isEqualTo(once);
    }

    @Test
    void withoutKeyStorageStaysPlaintext() {
        CryptoService.installAesKey("");

        assertThat(codec.encryptForStorage("es_live")).isEqualTo("es_live");
    }

    @Test
    void emptyValueStaysEmpty() {
        CryptoService.installAesKey(KEY);

        assertThat(codec.encryptForStorage("")).isEmpty();
        assertThat(codec.decryptStrict("", "sso_secret")).isEmpty();
    }

    @Test
    void viewDecryptsCiphertextSecrets() {
        CryptoService.installAesKey(KEY);
        EmbedChannelEntity ch = channel(codec.encryptForStorage("es_live"), codec.encryptForStorage("es_prev"));

        var view = codec.viewOf(ch);

        assertThat(view.channelId()).isEqualTo("ch-1");
        assertThat(view.current()).isEqualTo("es_live");
        assertThat(view.previous()).isEqualTo("es_prev");
        assertThat(view.previousExpiresAt()).isEqualTo(ch.getSsoSecretPrevExpiresAt());
    }

    @Test
    void viewTreatsPlaintextRowAsUnconfiguredWhenKeySet() {
        CryptoService.installAesKey(KEY);

        var view = codec.viewOf(channel("es_plain", "es_prev_plain"));

        assertThat(view.current()).isEmpty();
        assertThat(view.previous()).isEmpty();
    }

    @Test
    void viewTreatsPlaintextRowAsUsableWhenNoKey() {
        CryptoService.installAesKey("");

        var view = codec.viewOf(channel("es_plain", null));

        assertThat(view.current()).isEqualTo("es_plain");
    }

    @Test
    void viewDegradesBrokenCiphertextToEmptyInsteadOfThrowing() {
        CryptoService.installAesKey(KEY);

        var view = codec.viewOf(channel("enc:v1:not-valid-ciphertext", null));

        assertThat(view.current()).isEmpty();
    }

    @Test
    void revealRejectsPlaintextRowWhenKeySet() {
        CryptoService.installAesKey(KEY);

        assertThatThrownBy(() -> codec.decryptStrict("es_plain", "sso_secret"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void revealRejectsCiphertextWithoutKey() {
        CryptoService.installAesKey("");

        assertThatThrownBy(() -> codec.decryptStrict("enc:v1:AAAA", "sso_secret"))
                .isInstanceOf(RuntimeException.class);
    }
}
