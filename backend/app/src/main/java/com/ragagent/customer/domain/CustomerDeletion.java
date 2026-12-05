package com.ragagent.customer.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 注销留痕：租户级删除客户与平台级注销自然人各记一行，独立于 {@code audit_logs} 的保留期清理。
 *
 * <p>{@code level=platform} 时 {@code tenant_id=0}（系统通道写）；{@code identifier_hash}
 * 只存被注销标识的 HMAC，不落明文。</p>
 */
@TableName("customer_deletions")
public class CustomerDeletion {

    /** 租户管理员删除本租户客户。 */
    public static final String LEVEL_TENANT = "tenant";

    /** 平台级注销：删除自然人在全部租户的数据。 */
    public static final String LEVEL_PLATFORM = "platform";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String level;

    private Long tenantId;

    private Long passportId;

    private Long customerId;

    private String issuer;

    private String identifierHash;

    private String operator;

    private String reason;

    private Long erasedMemories;

    private Integer deletedSessions;

    private OffsetDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getPassportId() {
        return passportId;
    }

    public void setPassportId(Long passportId) {
        this.passportId = passportId;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public void setCustomerId(Long customerId) {
        this.customerId = customerId;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getIdentifierHash() {
        return identifierHash;
    }

    public void setIdentifierHash(String identifierHash) {
        this.identifierHash = identifierHash;
    }

    public String getOperator() {
        return operator;
    }

    public void setOperator(String operator) {
        this.operator = operator;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public Long getErasedMemories() {
        return erasedMemories;
    }

    public void setErasedMemories(Long erasedMemories) {
        this.erasedMemories = erasedMemories;
    }

    public Integer getDeletedSessions() {
        return deletedSessions;
    }

    public void setDeletedSessions(Integer deletedSessions) {
        this.deletedSessions = deletedSessions;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
