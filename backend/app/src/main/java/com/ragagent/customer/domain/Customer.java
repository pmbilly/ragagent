package com.ragagent.customer.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ragagent.framework.persistence.JsonbRawStringTypeHandler;
import java.time.OffsetDateTime;

/**
 * 租户内客户档案：一份 passport 在一个租户下的投影。
 *
 * <h2>租户维度</h2>
 * <p>{@code tenant_id} 是隔离的唯一维度，所有读写都以当前 {@code TenantContext} 限定；
 * {@code (tenant_id, passport_id)} 在未软删的行上唯一。</p>
 *
 * <h2>记忆归属</h2>
 * <p>记忆主体标识用 {@code embed_customer:<id>}，与本表主键对齐；因此删除客户时必须
 * 同步清理该主体的记忆条目，避免孤儿数据。</p>
 *
 * <h2>落库行为</h2>
 * <ul>
 *   <li>ID 由 DB 默认生成；应用侧 insert 前可留空。</li>
 *   <li>软删除走显式 {@code deleted_at IS NULL} 过滤，不挂 {@code @TableLogic}。</li>
 *   <li>{@code quota} 是 jsonb；Java 侧按原始文本直通，空对象兜底 {@code {}}。</li>
 * </ul>
 */
@TableName(value = "customers", autoResultMap = true)
public class Customer {

    public static final String STATUS_ACTIVE = "active";

    public static final String STATUS_DISABLED = "disabled";

    @TableId(value = "id", type = IdType.INPUT)
    private String id;

    private Long tenantId;

    private String passportId;

    private String displayName;

    private String avatar;

    private String status;

    /** 配额（会话数/消息数/存储），jsonb 原文；空对象表示不限。 */
    @TableField(value = "quota", typeHandler = JsonbRawStringTypeHandler.class)
    private String quota;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private OffsetDateTime deletedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getPassportId() {
        return passportId;
    }

    public void setPassportId(String passportId) {
        this.passportId = passportId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getQuota() {
        return quota;
    }

    public void setQuota(String quota) {
        this.quota = quota;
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
