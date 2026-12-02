package com.ragagent.channel.service.embed;

import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.repository.EmbedChannelRepository;
import com.ragagent.channel.support.ChannelAuthModes;
import com.ragagent.channel.support.EmbedAuditWrites;
import com.ragagent.channel.support.EmbedError;
import com.ragagent.channel.support.EmbedTokens;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * SSO 签名密钥的生命周期：轮换、吊销与回显。
 *
 * <p>单独成类有两个原因：① {@link EmbedChannelService} 已接近大文件棘轮上限，密钥生命周期
 * 与"渠道配置"是两件事；② 这块语义集中在
 * {@link com.ragagent.channel.support.CustomerIdentityToken} 的验签窗口上，改动时应当只影响这一处。</p>
 *
 * <h2>存储口径</h2>
 * <p>两把密钥经 {@link EmbedSecretCodec} 加密落库：轮换时新密钥加密写入、旧密钥密文**原样**
 * 降级为 prev（不解密再加密）；更新走三列定向 UPDATE，不与并行的整行保存互相覆盖。</p>
 */
@Component
public class EmbedSsoSecretService {

    /** 旧密钥的过渡窗口（秒）：默认 24 小时，够宿主完成无缝换钥；需要立刻切断走 {@link #revoke}。 */
    public static final long PREV_GRACE_SECONDS = 24 * 60 * 60L;

    /** 过渡窗口上限（秒）：一周。超过即 400。 */
    public static final long MAX_GRACE_SECONDS = 7 * 24 * 60 * 60L;

    private final EmbedChannelService channels;
    private final EmbedChannelRepository repository;
    private final EmbedSecretCodec secretCodec;
    private final AuditWritePort auditWritePort;

    public EmbedSsoSecretService(EmbedChannelService channels, EmbedChannelRepository repository,
                             EmbedSecretCodec secretCodec, AuditWritePort auditWritePort) {
        this.channels = channels;
        this.repository = repository;
        this.secretCodec = secretCodec;
        this.auditWritePort = auditWritePort;
    }

    /** 轮换结果：新密钥明文（只在此出现一次）与"更早的 prev 被丢弃"标记。 */
    public record RotationResult(String ssoSecret, boolean droppedPrevious) {
    }

    /**
     * 轮换密钥：当前密钥（原样存储值）降级为 prev 并写入到期时刻，返回新密钥明文。
     *
     * @param graceSeconds 旧密钥过渡窗口；{@code 0} 表示不保留 prev（立即切断），
     *                     缺省 {@value #PREV_GRACE_SECONDS}，上限 {@value #MAX_GRACE_SECONDS}
     */
    public RotationResult rotate(long tenantId, String channelId, long graceSeconds) {
        if (graceSeconds < 0 || graceSeconds > MAX_GRACE_SECONDS) {
            throw EmbedError.validation(ChannelCode.GRACE_SECONDS_RANGE, String.valueOf(MAX_GRACE_SECONDS));
        }
        EmbedChannelEntity channel = channels.getOwnedChannel(tenantId, channelId);
        String secret = EmbedTokens.generateSsoSecret();
        OffsetDateTime now = OffsetDateTime.now();
        // prev 取当前密钥的**原样存储值**：已是密文就原样降级；明文历史行在这里被加密治愈。
        String previous = channel.getSsoSecret();
        boolean hadPrevious = previous != null && !previous.isEmpty();
        boolean dropped = hadPrevious && hasText(channel.getSsoSecretPrev());
        channel.setSsoSecret(secretCodec.encryptForStorage(secret));
        channel.setSsoSecretPrev(hadPrevious ? secretCodec.encryptForStorage(previous) : null);
        channel.setSsoSecretPrevExpiresAt(hadPrevious ? now.plusSeconds(graceSeconds) : null);
        channel.setUpdatedAt(now);
        if (!repository.updateSsoSecrets(tenantId, channel)) {
            throw EmbedError.channelNotFound();
        }
        EmbedAuditWrites.adminAction(auditWritePort, tenantId, AuditAction.EMBED_SSO_SECRET_ROTATED,
                channelId, "{\"graceSeconds\":" + graceSeconds + ",\"droppedPrevious\":" + dropped + "}");
        return new RotationResult(secret, dropped);
    }

    /**
     * 立即吊销旧密钥（清空 prev 与到期时刻）。
     *
     * @return 是否真的吊销了一条旧密钥；没有旧密钥时返回 false（幂等）
     */
    public boolean revoke(long tenantId, String channelId) {
        EmbedChannelEntity channel = channels.getOwnedChannel(tenantId, channelId);
        if (!hasText(channel.getSsoSecretPrev())) {
            return false;
        }
        channel.setSsoSecretPrev(null);
        channel.setSsoSecretPrevExpiresAt(null);
        channel.setUpdatedAt(OffsetDateTime.now());
        if (!repository.updateSsoSecrets(tenantId, channel)) {
            throw EmbedError.channelNotFound();
        }
        EmbedAuditWrites.adminAction(auditWritePort, tenantId, AuditAction.EMBED_SSO_SECRET_REVOKED, channelId, "");
        return true;
    }

    /**
     * 管理面回显当前密钥明文（仅 ADMIN 路由可达，每次回显写审计；密钥本身不进审计）。
     * 未配置密钥 → 404；解密失败（密钥损坏/缺失）按管理面错误形态落 500。
     */
    public String reveal(long tenantId, String channelId) {
        EmbedChannelEntity channel = channels.getOwnedChannel(tenantId, channelId);
        String stored = channel.getSsoSecret();
        if (!hasText(stored)) {
            throw EmbedError.channelNotFound();
        }
        String secret = secretCodec.decryptStrict(stored, "sso_secret");
        EmbedAuditWrites.adminAction(auditWritePort, tenantId, AuditAction.EMBED_SSO_SECRET_REVEALED, channelId, "");
        return secret;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isEmpty();
    }

    /**
     * 创建身份模式渠道时自动生成签名密钥（密文落库；明文经 reveal 端点按需取，每次回显写审计）。
     */
    public static void ensureCreateSecret(EmbedChannelEntity channel, EmbedSecretCodec codec) {
        if (!ChannelAuthModes.ANONYMOUS.equals(ChannelAuthModes.normalize(channel.getAuthMode()))
                && !hasText(channel.getSsoSecret())) {
            channel.setSsoSecret(codec.encryptForStorage(EmbedTokens.generateSsoSecret()));
        }
    }

    /** 启用的身份模式渠道必须有签名密钥（密钥被清空后不允许继续对外要求登录）。 */
    public static void requireEnabledSecret(EmbedChannelEntity channel) {
        if (channel.isEnabled() && !ChannelAuthModes.ANONYMOUS.equals(
                ChannelAuthModes.normalize(channel.getAuthMode())) && !hasText(channel.getSsoSecret())) {
            throw EmbedError.validation(ChannelCode.SSO_SECRET_REQUIRED);
        }
    }

}
