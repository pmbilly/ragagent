package com.ragagent.auth.adapter;

import com.ragagent.auth.repository.TenantRepository;
import com.ragagent.storage.api.TenantStorageBackendPort;
import org.springframework.stereotype.Component;

/**
 * {@link TenantStorageBackendPort} 的租户域实现：只依赖 {@link TenantRepository}，
 * 存储域不再直查 {@code tenants}。
 */
@Component
public class TenantStorageBackendAdapter implements TenantStorageBackendPort {

    private final TenantRepository tenantRepository;

    public TenantStorageBackendAdapter(TenantRepository tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    @Override
    public String defaultBackendId(long tenantId) {
        return tenantRepository.defaultStorageBackendId(tenantId);
    }

    @Override
    public int countDefaultBackend(long tenantId, long backendId) {
        return tenantRepository.countDefaultStorageBackend(tenantId, backendId);
    }

    @Override
    public void setDefaultBackendId(long tenantId, String backendId) {
        tenantRepository.setDefaultStorageBackendId(tenantId, backendId);
    }
}
