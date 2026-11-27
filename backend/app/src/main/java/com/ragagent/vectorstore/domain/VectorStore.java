package com.ragagent.vectorstore.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.vectorstore.api.VectorStoreCode;
import java.time.OffsetDateTime;

/**
 * vector_stores 表实体（迁移 000032）。
 * connection_config / index_config 两 jsonb 列均有 PG DEFAULT（'{}'）——
 * 实体恒持非 null 对象，不依赖列默认。
 */
@TableName(value = "vector_stores", autoResultMap = true)
public class VectorStore {

    @TableId(type = IdType.INPUT)
    private String id;
    private Long tenantId;
    private String name;
    private String engineType;
    @TableField(typeHandler = ConnectionConfigTypeHandler.class)
    private ConnectionConfig connectionConfig;
    @TableField(typeHandler = IndexConfigTypeHandler.class)
    private IndexConfig indexConfig;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private OffsetDateTime deletedAt;

    public String getId() { return id; }
    public void setId(String v) { id = v; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long v) { tenantId = v; }
    public String getName() { return name; }
    public void setName(String v) { name = v; }
    public String getEngineType() { return engineType; }
    public void setEngineType(String v) { engineType = v; }
    public ConnectionConfig getConnectionConfig() { return connectionConfig; }
    public void setConnectionConfig(ConnectionConfig v) { connectionConfig = v; }
    public IndexConfig getIndexConfig() { return indexConfig; }
    public void setIndexConfig(IndexConfig v) { indexConfig = v; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime v) { createdAt = v; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime v) { updatedAt = v; }
    public OffsetDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(OffsetDateTime v) { deletedAt = v; }

    /** 校验（name/engine/tenant 必填 + 引擎白名单） */
    public void validate() {
        if (name == null || name.isEmpty()) {
            throw BizException.of(VectorStoreCode.NAME_REQUIRED, 400);
        }
        if (!VectorStoreEngines.isValidEngineType(engineType)) {
            throw BizException.of(VectorStoreCode.ENGINE_TYPE_UNSUPPORTED, 400, engineType);
        }
        if (tenantId == null || tenantId == 0) {
            throw BizException.of(VectorStoreCode.TENANT_REQUIRED, 400);
        }
    }

    static BizException validation(String message) {
        return new BizException(
                AppError.validation(message));
    }
}
