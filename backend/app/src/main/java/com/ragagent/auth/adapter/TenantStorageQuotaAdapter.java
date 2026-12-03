package com.ragagent.auth.adapter;

import com.ragagent.auth.api.TenantStorageQuotaPort;
import com.ragagent.auth.domain.Tenant;
import com.ragagent.auth.repository.TenantRepository;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

/**
 * {@link TenantStorageQuotaPort} 的租户域实现。
 *
 * <p>配额读写都发生在租户表的属主域：Adapter 只依赖 {@link TenantRepository}，
 * 不再直注 Mapper，也不再用 JdbcTemplate 拼 {@code GREATEST}。</p>
 */
@Component
public class TenantStorageQuotaAdapter implements TenantStorageQuotaPort {

    private final TenantRepository tenantRepository;

    public TenantStorageQuotaAdapter(TenantRepository tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    @Override
    public TenantQuotaView quotaView(long tenantId) {
        Tenant t = tenantRepository.byIdIncludingDeleted(tenantId);
        if (t == null) {
            return null;
        }
        long quota = t.getStorageQuota() == null ? 0L : t.getStorageQuota();
        long used = t.getStorageUsed() == null ? 0L : t.getStorageUsed();
        return new TenantQuotaView(tenantId, quota, used);
    }

    @Override
    public int applyDefaultStorageQuota(long quotaBytes) {
        return tenantRepository.applyDefaultStorageQuota(quotaBytes);
    }

    @Override
    public void adjustUsed(long tenantId, long delta) {
        tenantRepository.adjustStorageUsed(tenantId, delta, OffsetDateTime.now());
    }
}
