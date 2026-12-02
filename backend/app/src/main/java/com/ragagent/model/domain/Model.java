package com.ragagent.model.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ragagent.modelruntime.api.ModelParameters;
import java.time.OffsetDateTime;


/**
 * models 表实体。
 *
 * 落库行为清单：
 * - 软删除 → 显式 isNull("deleted_at")（同 users/tenants 约定）
 * - id 为空 → MyBatis-Plus ASSIGN_ID 雪花主键；code 是稳定自然键（NOT NULL）
 * - parameters jsonb：写前加密 api_key/app_secret、读后宽容解密 → {@link ModelParametersTypeHandler}
 * - is_builtin / managed_by 列由迁移 000001 添加
 * - 更新 = 全列更新含零值：Java 用 updateById（primitive boolean/int
 *   恒写入，String 默认 "" 非 null）
 * - GetByID/List 可见性：WHERE (tenant_id = ? OR is_builtin = true)（内建模型全租户可见）
 */
@TableName(value = "models", autoResultMap = true)
public class Model {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 稳定自然键（YAML/运维按 {@code (tenant_id, code)} 对账）；外部 ID 仍是 {@code id} 的十进制字符串。 */
    private String code;
    private Long tenantId;
    private String name;
    private String displayName;
    private String type;
    private String source;
    private String description;
    @TableField(typeHandler = ModelParametersTypeHandler.class)
    private ModelParameters parameters;
    private boolean isDefault;
    private boolean isBuiltin;
    /** 默认 ''；yaml = 内置 YAML 托管 */
    private String managedBy;
    private String status;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private OffsetDateTime deletedAt;

    public Long getId() { return id; }
    public void setId(Long v) { id = v; }
    public String getCode() { return code == null ? "" : code; }
    public void setCode(String v) { code = v == null ? "" : v; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long v) { tenantId = v; }
    public String getName() { return name; }
    public void setName(String v) { name = v == null ? "" : v; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String v) { displayName = v == null ? "" : v; }
    public String getType() { return type; }
    public void setType(String v) { type = v == null ? "" : v; }
    public String getSource() { return source; }
    public void setSource(String v) { source = v == null ? "" : v; }
    public String getDescription() { return description; }
    public void setDescription(String v) { description = v == null ? "" : v; }
    public ModelParameters getParameters() {
        if (parameters == null) {
            parameters = new ModelParameters();
        }
        return parameters;
    }
    public void setParameters(ModelParameters v) { parameters = v; }
    public boolean isIsDefault() { return isDefault; }
    public void setIsDefault(boolean v) { isDefault = v; }
    public boolean isIsBuiltin() { return isBuiltin; }
    public void setIsBuiltin(boolean v) { isBuiltin = v; }
    public String getManagedBy() { return managedBy; }
    public void setManagedBy(String v) { managedBy = v == null ? "" : v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v == null ? "" : v; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime v) { createdAt = v; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime v) { updatedAt = v; }
    public OffsetDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(OffsetDateTime v) { deletedAt = v; }
}
