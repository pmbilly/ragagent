package com.ragagent.channel.service.embed;

import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.support.CustomerIdentityToken;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.CryptoService;
import com.ragagent.framework.security.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * embed 渠道密钥列（{@code sso_secret} / {@code sso_secret_prev} / {@code webhook_secret}）
 * 的加解密收口：经 {@link CryptoService}（AES-256-GCM，{@code enc:v1:} 前缀）加密落库。
 *
 * <h2>实体里永远是密文</h2>
 * <p>渠道行在每个公开请求上都被整行加载并挂到 request attribute 上，读实体时透明解密会把明文
 * 散布到所有请求——所以加密只发生在写入口（轮换 / 更新 webhook 密钥），解密只发生在两个用点：
 * 换票验签（{@link #viewOf}，宽容）与管理面回显（{@link #decryptStrict}，严格）。</p>
 *
 * <h2>严格口径（比平台宽容读取更紧）</h2>
 * <ul>
 *   <li>带 {@code enc:v1:} 前缀：解密；解不开（密钥缺失/轮换）在回显路径上抛，
 *       在验签路径上按未配置处理——公开聊天不因密钥基础设施问题 500。</li>
 *   <li>不带前缀且已配置 {@code SYSTEM_AES_KEY}：视为损坏，按未配置处理并记日志——
 *       拿到库写权限的人把密文换回明文密钥即可冒充客户，明文形态因此不被承认。</li>
 *   <li>不带前缀且未配置密钥：原样返回（部署没配钥时不假装加密，与平台加密列同口径）。</li>
 * </ul>
 */
@Component
public class EmbedSecretCodec {

    private static final Logger log = LoggerFactory.getLogger(EmbedSecretCodec.class);

    private final CryptoService cryptoService;

    public EmbedSecretCodec(CryptoService cryptoService) {
        this.cryptoService = cryptoService;
    }

    /** 写入前的加密：空值原样、已是密文原样、未配钥降级明文。 */
    public String encryptForStorage(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        byte[] key = cryptoService.getAESKey();
        if (key == null) {
            return plaintext;
        }
        return cryptoService.encryptAESGCM(plaintext, key);
    }

    /**
     * 换票验签用的密钥视图：宽容解密（解不开/明文行按未配置），渠道 id 与旧钥到期时刻随行。
     */
    public CustomerIdentityToken.SecretView viewOf(EmbedChannelEntity channel) {
        String channelId = IdCodec.format(channel.getId());
        return new CustomerIdentityToken.SecretView(
                channelId,
                lenientDecrypt(channelId, channel.getSsoSecret(), "sso_secret"),
                lenientDecrypt(channelId, channel.getSsoSecretPrev(), "sso_secret_prev"),
                channel.getSsoSecretPrevExpiresAt());
    }

    /**
     * 管理面回显用的严格解密：已配钥时拒绝明文形态、解不开就上抛（由管理面错误形态落 500）。
     *
     * @param column 列名，仅用于日志定位
     */
    public String decryptStrict(String stored, String column) {
        if (stored == null || stored.isEmpty()) {
            return "";
        }
        if (!stored.startsWith(CryptoService.ENC_PREFIX)) {
            if (cryptoService.getAESKey() != null) {
                throw new IllegalStateException(
                        "embed channel " + column + " holds a plaintext value while SYSTEM_AES_KEY is configured");
            }
            return stored;
        }
        return cryptoService.decryptStoredSecret(stored);
    }

    /** 验签路径的宽容解密：任何失败都按未配置处理（空串），只记日志。 */
    private String lenientDecrypt(String channelId, String stored, String column) {
        if (stored == null || stored.isEmpty()) {
            return "";
        }
        if (!stored.startsWith(CryptoService.ENC_PREFIX)) {
            if (cryptoService.getAESKey() != null) {
                log.warn("[crypto] embed channel {}: {} holds plaintext while SYSTEM_AES_KEY is "
                        + "configured, treating as unconfigured", LogSanitizer.sanitize(channelId), column);
                return "";
            }
            return stored;
        }
        try {
            return cryptoService.decryptStoredSecret(stored);
        } catch (RuntimeException e) {
            log.warn("[crypto] embed channel {}: {} decrypt failed (SYSTEM_AES_KEY missing/rotated?), "
                    + "treating as unconfigured", LogSanitizer.sanitize(channelId), column);
            return "";
        }
    }
}
