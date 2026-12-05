package com.ragagent.framework.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 身份标识加密材料：HMAC 查找键（{@code RAGAGENT_IDENTITY_HMAC_KEY}）。
 *
 * <p>与 {@code SYSTEM_AES_KEY} 同一层的部署机密：AES 承担"可解回原文"，HMAC 承担
 * "等值查找但不落明文"。HMAC 键一旦更换，既有标识的哈希全部失配（登录会当新用户），
 * 因此生产缺配置时 fail-fast（{@code hmac-required=true}），不采用随机兜底。</p>
 *
 * <p>测试/本地未配置且未要求时由 {@code PassportIdentityCodec} 在进程内随机生成——
 * 只用于单测，进程重启即失配。</p>
 */
@ConfigurationProperties(prefix = "ragagent.identity")
public record IdentityCryptoProperties(String hmacKey, boolean hmacRequired) {

    public IdentityCryptoProperties {
        hmacKey = hmacKey == null ? "" : hmacKey;
    }
}
