package com.ragagent.customer.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 全局身份：一个自然人对外部世界的唯一标识，不带租户维度。
 *
 * <h2>为什么与 users 分开</h2>
 * <p>{@code users} 只承载员工/后台账号；客户身份独立成表，避免 RBAC 角色语义与 C 端混淆，
 * 也让 C 端专属字段（配额、IM 绑定）不污染员工表。</p>
 *
 * <h2>唯一性</h2>
 * <p>{@code (kind, identifier)} 在未软删的行上唯一：同一宿主用户在同租户无论从哪个渠道进来，
 * 都归到同一条 passport，从而复用同一份客户档案与记忆。</p>
 *
 * <h2>落库行为</h2>
 * <ul>
 *   <li>ID 由 DB 默认 {@code uuid_generate_v4()} 生成；应用侧 insert 前可留空。</li>
 *   <li>软删除走显式 {@code deleted_at IS NULL} 过滤，不挂 {@code @TableLogic}。</li>
 *   <li>{@code credential_hash} 只存摘要，明文密码与本表无关。</li>
 * </ul>
 */
@TableName("passports")
public class Passport {

    /** 宿主 SSO 回填的身份类型。 */
    public static final String KIND_HOST_SSO = "host_sso";

    public static final String STATUS_ACTIVE = "active";

    public static final String STATUS_DISABLED = "disabled";

    @TableId(value = "id", type = IdType.INPUT)
    private String id;

    private String kind;

    private String identifier;

    private String credentialHash;

    private String status;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private OffsetDateTime deletedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getIdentifier() {
        return identifier;
    }

    public void setIdentifier(String identifier) {
        this.identifier = identifier;
    }

    public String getCredentialHash() {
        return credentialHash;
    }

    public void setCredentialHash(String credentialHash) {
        this.credentialHash = credentialHash;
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
