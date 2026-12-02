package com.ragagent.channel;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.TestSchema;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.mapper.EmbedChannelMapper;
import com.ragagent.channel.service.embed.EmbedChannelService;
import com.ragagent.channel.service.embed.EmbedSecretCodec;
import com.ragagent.channel.service.embed.EmbedSsoSecretService;
import com.ragagent.channel.support.CustomerIdentityToken;
import com.ragagent.framework.security.CryptoService;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * embed_channels 的认证三列在真 SQL 上必须往返。
 *
 * <p>回归背景（2026-11-24 实测）：C2a/C2b-1 给表加了 {@code auth_mode} / {@code sso_secret} /
 * {@code sso_secret_prev}，实体、迁移、行视图都改了，但 {@link EmbedChannelMapper} 的
 * INSERT / UPDATE 是**显式列清单**，漏了这三列 —— 结果是「轮换 SSO 密钥返回 200 但库里没写」、
 * 「authMode 永久回落 anonymous」。契约测试用的是内存行视图，抓不到这类持久化缺口。</p>
 *
 * <p>2026-11-25（L1）起三列经 {@link EmbedSecretCodec} 加密落库：本类同时钉住「装了
 * {@code SYSTEM_AES_KEY} 时库里是密文、轮换窗口仍可用、明文行按未配置处理」与
 * 「轮换/吊销只写三列的定向 UPDATE」。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class EmbedChannelPersistenceTest {

    private static final long TENANT = 10021L;
    /** 恰 32 字节的测试密钥（CryptoService 要求）。 */
    private static final String AES_KEY = "0123456789abcdef0123456789abcdef";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EmbedChannelMapper mapper;
    @Autowired
    private EmbedSsoSecretService ssoSecretService;
    @Autowired
    private EmbedSecretCodec codec;
    @Autowired
    private EmbedChannelService channelService;

    private String savedKey;

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        savedKey = CryptoService.rawAesKey();
    }

    @AfterEach
    void restoreKey() {
        CryptoService.installAesKey(savedKey);
    }

    private static EmbedChannelEntity newChannel() {
        EmbedChannelEntity e = new EmbedChannelEntity();
        e.setId(IdWorker.getId());
        e.setTenantId(TENANT);
        e.setAgentId("builtin-quick-answer");
        e.setName("渠道");
        e.setEnabled(true);
        e.setAuthMode("anonymous");
        e.setPublishToken("pub-1");
        e.setAllowedOrigins("[]");
        e.setWelcomeMessage("");
        e.setRateLimitPerMinute(30);
        e.setRateLimitPerDay(10000);
        e.setPrimaryColor("");
        e.setPageTitle("");
        e.setHeaderTitleMode("channel");
        e.setShowSuggestedQuestions(true);
        e.setShowThinking(false);
        e.setWidgetPosition("bottom-right");
        e.setAllowWebSearch(false);
        e.setAllowFileUpload(false);
        e.setDefaultLocale("");
        e.setWebhookUrl("");
        e.setWebhookSecret("");
        e.setLauncherIcon("");
        e.setCreatedAt(OffsetDateTime.now());
        e.setUpdatedAt(OffsetDateTime.now());
        return e;
    }

    @Test
    void authModeAndSsoSecretSurviveInsert() {
        EmbedChannelEntity e = newChannel();
        e.setAuthMode("required");
        e.setSsoSecret("es_live");
        e.setSsoSecretPrev("es_prev");

        mapper.insertChannel(e);

        EmbedChannelEntity loaded = mapper.getById(e.getId());
        assertThat(loaded.getAuthMode()).isEqualTo("required");
        assertThat(loaded.getSsoSecret()).isEqualTo("es_live");
        assertThat(loaded.getSsoSecretPrev()).isEqualTo("es_prev");
    }

    @Test
    void saveChannelPersistsRotatedSecretAndModeChange() {
        EmbedChannelEntity e = newChannel();
        e.setAuthMode("anonymous");
        mapper.insertChannel(e);

        EmbedChannelEntity loaded = mapper.getById(e.getId());
        loaded.setAuthMode("upgradeable");
        loaded.setSsoSecret("es_new");
        loaded.setSsoSecretPrev("es_old");
        OffsetDateTime grace = OffsetDateTime.now().plusHours(24).withNano(0);
        loaded.setSsoSecretPrevExpiresAt(grace);
        loaded.setUpdatedAt(OffsetDateTime.now());
        mapper.saveChannel(loaded);

        EmbedChannelEntity after = mapper.getById(e.getId());
        assertThat(after.getAuthMode()).isEqualTo("upgradeable");
        assertThat(after.getSsoSecret()).isEqualTo("es_new");
        assertThat(after.getSsoSecretPrev()).isEqualTo("es_old");
        assertThat(after.getSsoSecretPrevExpiresAt()).isEqualTo(grace);
    }

    @Test
    void rotateUnderSystemKeyEncryptsAtRestAndKeepsRotationWindow() {
        CryptoService.installAesKey(AES_KEY);
        EmbedChannelEntity e = newChannel();
        e.setSsoSecret("es_old_plain-0123456789abcdef0123456789abcd");
        mapper.insertChannel(e);

        EmbedSsoSecretService.RotationResult result = ssoSecretService.rotate(TENANT, String.valueOf(e.getId()), 3600L);

        assertThat(result.ssoSecret()).startsWith("es_");
        assertThat(result.droppedPrevious()).isFalse();
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT sso_secret, sso_secret_prev, sso_secret_prev_expires_at FROM embed_channels WHERE id = ?",
                e.getId());
        assertThat((String) row.get("sso_secret")).startsWith("enc:v1:");
        assertThat((String) row.get("sso_secret_prev")).startsWith("enc:v1:");
        assertThat(codec.decryptStrict((String) row.get("sso_secret_prev"), "sso_secret_prev"))
                .isEqualTo("es_old_plain-0123456789abcdef0123456789abcd");
        assertThat(row.get("sso_secret_prev_expires_at")).isNotNull();

        EmbedChannelEntity loaded = mapper.getById(e.getId());
        // 旧密钥在过渡窗口内仍可验签（即使轮换前它是明文行）
        assertThat(CustomerIdentityToken.verify(channelService.ssoSecretView(loaded),
                CustomerIdentityToken.sign("es_old_plain-0123456789abcdef0123456789abcd", String.valueOf(e.getId()), "u-1", "", 300)).payload())
                .isNotNull();
        // 新密钥可验签；实体里读到的是密文
        assertThat(loaded.getSsoSecret()).startsWith("enc:v1:");
        assertThat(CustomerIdentityToken.verify(channelService.ssoSecretView(loaded),
                CustomerIdentityToken.sign(result.ssoSecret(), String.valueOf(e.getId()), "u-1", "", 300)).payload())
                .isNotNull();
        Integer rotated = jdbc.queryForObject(
                "SELECT COUNT(1) FROM audit_logs WHERE action = 'embed_channel.sso_secret_rotated' "
                        + "AND target_id = ?",
                Integer.class, e.getId());
        assertThat(rotated).isEqualTo(1);
    }

    @Test
    void secondRotateDropsFirstPreviousAndReportsIt() {
        CryptoService.installAesKey(AES_KEY);
        EmbedChannelEntity e = newChannel();
        e.setSsoSecret("es_first");
        mapper.insertChannel(e);

        ssoSecretService.rotate(TENANT, String.valueOf(e.getId()), 3600L);
        EmbedSsoSecretService.RotationResult second = ssoSecretService.rotate(TENANT, String.valueOf(e.getId()), 3600L);

        assertThat(second.droppedPrevious()).isTrue();
    }

    @Test
    void rotateRejectsOutOfRangeGrace() {
        EmbedChannelEntity e = newChannel();
        mapper.insertChannel(e);

        org.assertj.core.api.Assertions
                .assertThatThrownBy(() -> ssoSecretService.rotate(TENANT, String.valueOf(e.getId()), -1L))
                .isInstanceOf(com.ragagent.channel.support.EmbedError.class);
        org.assertj.core.api.Assertions
                .assertThatThrownBy(() -> ssoSecretService.rotate(TENANT, String.valueOf(e.getId()), 7 * 24 * 60 * 60L + 1))
                .isInstanceOf(com.ragagent.channel.support.EmbedError.class);
    }

    @Test
    void revokeClearsPreviousImmediatelyAndIsIdempotent() {
        CryptoService.installAesKey(AES_KEY);
        EmbedChannelEntity e = newChannel();
        e.setSsoSecret("es_cur");
        mapper.insertChannel(e);
        ssoSecretService.rotate(TENANT, String.valueOf(e.getId()), 3600L);

        assertThat(ssoSecretService.revoke(TENANT, String.valueOf(e.getId()))).isTrue();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT sso_secret_prev, sso_secret_prev_expires_at FROM embed_channels WHERE id = ?", e.getId());
        assertThat(row.get("sso_secret_prev")).isNull();
        assertThat(row.get("sso_secret_prev_expires_at")).isNull();
        assertThat(ssoSecretService.revoke(TENANT, String.valueOf(e.getId()))).isFalse();
        Integer revoked = jdbc.queryForObject(
                "SELECT COUNT(1) FROM audit_logs WHERE action = 'embed_channel.sso_secret_revoked' "
                        + "AND target_id = ?",
                Integer.class, e.getId());
        assertThat(revoked).isEqualTo(1);
    }

    @Test
    void plaintextCurrentIsUnusableUnderSystemKey() {
        CryptoService.installAesKey(AES_KEY);
        EmbedChannelEntity e = newChannel();
        e.setSsoSecret("es_plain-0123456789abcdef0123456789abcdef");
        mapper.insertChannel(e);

        assertThat(CustomerIdentityToken.verify(channelService.ssoSecretView(mapper.getById(e.getId())),
                CustomerIdentityToken.sign("es_plain-0123456789abcdef0123456789abcdef", String.valueOf(e.getId()), "u-1", "", 300)).payload())
                .isNull();
    }

    @Test
    void rotateWithoutKeyStoresPlaintext() {
        CryptoService.installAesKey("");
        EmbedChannelEntity e = newChannel();
        e.setSsoSecret("es_old");
        mapper.insertChannel(e);

        EmbedSsoSecretService.RotationResult result = ssoSecretService.rotate(TENANT, String.valueOf(e.getId()), 86400L);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT sso_secret, sso_secret_prev FROM embed_channels WHERE id = ?", e.getId());
        assertThat((String) row.get("sso_secret")).isEqualTo(result.ssoSecret()).startsWith("es_");
        assertThat((String) row.get("sso_secret_prev")).isEqualTo("es_old");
    }
}
