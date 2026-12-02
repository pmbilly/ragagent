package com.ragagent.customer.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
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
 *   <li>ID 由应用侧雪花算法（MyBatis-Plus {@code ASSIGN_ID}）生成。</li>
 *   <li>软删除走显式 {@code deleted_at IS NULL} 过滤，不挂 {@code @TableLogic}。</li>
 * </ul>
 */
@TableName(value = "customers", autoResultMap = true)
public class Customer {

    public static final String STATUS_ACTIVE = "active";

    public static final String STATUS_DISABLED = "disabled";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long passportId;

    private String displayName;

    private String avatar;

    private String status;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private OffsetDateTime deletedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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
