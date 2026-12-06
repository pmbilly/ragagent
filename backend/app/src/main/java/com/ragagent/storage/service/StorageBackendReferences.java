package com.ragagent.storage.service;

import com.ragagent.storage.api.StorageReferenceProvider;
import com.ragagent.storage.api.TenantStorageBackendPort;
import org.springframework.stereotype.Service;

/**
 * 存储后端守卫所需的跨域引用门面：把「租户默认后端」（auth 实现）与
 * 「知识库绑定计数」（knowledge 实现）收拢为一个协作者。
 *
 * <p>StorageBackendService 的构造参数保持在 7 个以内（参数上限守卫）；跨域语义不变：存储域只持
 * 两端口的契约，不直查 {@code tenants} / {@code knowledge_bases}。</p>
 */
@Service
public class StorageBackendReferences {

    private final TenantStorageBackendPort tenantPort;
    private final StorageReferenceProvider storageReferences;

    public StorageBackendReferences(TenantStorageBackendPort tenantPort,
            StorageReferenceProvider storageReferences) {
        this.tenantPort = tenantPort;
        this.storageReferences = storageReferences;
    }

    public String defaultBackendId(long tenantId) {
        return tenantPort.defaultBackendId(tenantId);
    }

    public int countDefaultBackend(long tenantId, long backendId) {
        return tenantPort.countDefaultBackend(tenantId, backendId);
    }

    public void setDefaultBackendId(long tenantId, String backendId) {
        tenantPort.setDefaultBackendId(tenantId, backendId);
    }

    public int countBoundKnowledgeBases(long tenantId, long storageBackendId) {
        return storageReferences.countBoundKnowledgeBases(tenantId, storageBackendId);
    }
}
