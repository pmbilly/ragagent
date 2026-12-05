package com.ragagent.customer.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 全局身份标识：一个自然人（passport）可挂多条标识（宿主 sub / 手机号 / 邮箱 / IM openid）。
 *
 * <h2>不存明文</h2>
 * <p>{@code identifier_enc} 是 AES-GCM 密文（{@code pid:v1:} 前缀），{@code identifier_hash}
 * 是 HMAC-SHA256 查找键——唯一索引落在 (issuer, kind, country_code, hash) 上。
 * 归一化在写入前完成：手机号去分隔符但不补区号，邮箱 trim+lower。</p>
 *
 * <h2>跨租户共享</h2>
 * <p>同 issuer 下不同租户共享一条 passport（issuer 缺省为 {@code tenant:<tenantId>}，
 * 宿主自定义 {@code iss} 时按自定义值隔离品牌域）。</p>
 */
@TableName("passport_identifiers")
public class PassportIdentifier {

    /** 宿主 SSO 的主体标识。 */
    public static final String KIND_HOST_SSO = "host_sso";

    /** 手机号标识（带区号）。 */
    public static final String KIND_PHONE = "phone";

    /** 邮箱标识。 */
    public static final String KIND_EMAIL = "email";

    /** IM 平台 openid 标识。 */
    public static final String KIND_IM_OPENID = "im_openid";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private Long passportId;

    private String kind;

    private String issuer;

    private String countryCode;

    private String identifierHash;

    private String identifierEnc;

    private String displayNameEnc;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private OffsetDateTime deletedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getPassportId() {
        return passportId;
    }

    public void setPassportId(Long passportId) {
        this.passportId = passportId;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public String getIdentifierHash() {
        return identifierHash;
    }

    public void setIdentifierHash(String identifierHash) {
        this.identifierHash = identifierHash;
    }

    public String getIdentifierEnc() {
        return identifierEnc;
    }

    public void setIdentifierEnc(String identifierEnc) {
        this.identifierEnc = identifierEnc;
    }

    public String getDisplayNameEnc() {
        return displayNameEnc;
    }

    public void setDisplayNameEnc(String displayNameEnc) {
        this.displayNameEnc = displayNameEnc;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public OffsetDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(OffsetDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }
}
