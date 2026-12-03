package com.ragagent.auth.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ragagent.auth.domain.Tenant;
import com.ragagent.auth.mapper.TenantMapper;
import com.ragagent.framework.persistence.PageRequests;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 租户表的 MyBatis-Plus 门面：所有 {@code tenants} 条件构造收口在这里。 */
@Repository
public class TenantRepository {

    private final TenantMapper mapper;

    public TenantRepository(TenantMapper mapper) {
        this.mapper = mapper;
    }

    public Tenant byId(long id) {
        return mapper.selectOne(new LambdaQueryWrapper<Tenant>()
                .eq(Tenant::getId, id)
                .isNull(Tenant::getDeletedAt)
                .last("LIMIT 1"));
    }

    public Tenant byIdIncludingDeleted(long id) {
        return mapper.selectById(id);
    }

    /**
     * 默认存储后端 id（{@code tenants.default_storage_backend_id}）。
     *
     * <p>与旧 storage JDBC 语句语义一致：只看主键、不过滤软删（租户已删不影响存储后端
     * 解析的历史行为）。</p>
     */
    public String defaultStorageBackendId(long tenantId) {
        Tenant tenant = mapper.selectById(tenantId);
        return tenant == null ? null : tenant.getDefaultStorageBackendId();
    }

    /**
     * 默认后端引用计数（按主键唯一，返回值 0/1）。
     *
     * <p>旧 SQL 是 {@code SELECT COUNT(*) FROM tenants WHERE id=? AND
     * default_storage_backend_id=?}；按主键取行后在内存判定等价，且不再新增跨域 SQL。</p>
     */
    public int countDefaultStorageBackend(long tenantId, long backendId) {
        Tenant tenant = mapper.selectById(tenantId);
        String current = tenant == null ? null : tenant.getDefaultStorageBackendId();
        if (current == null || current.isBlank()) {
            return 0;
        }
        try {
            return Long.parseLong(current.trim()) == backendId ? 1 : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 只回写默认存储后端列（其余字段 null 不参与 SET）。 */
    public void setDefaultStorageBackendId(long tenantId, String backendId) {
        Tenant patch = new Tenant();
        patch.setId(tenantId);
        patch.setDefaultStorageBackendId(backendId);
        mapper.updateById(patch);
    }

    public List<Tenant> byIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<Tenant>()
                .in(Tenant::getId, ids)
                .isNull(Tenant::getDeletedAt));
    }

    public List<Tenant> listAll() {
        return mapper.selectList(new LambdaQueryWrapper<Tenant>()
                .isNull(Tenant::getDeletedAt)
                .orderByDesc(Tenant::getCreatedAt));
    }

    public List<Tenant> listLive() {
        return mapper.selectList(new LambdaQueryWrapper<Tenant>()
                .isNull(Tenant::getDeletedAt));
    }

    public long count(String escapedKeyword, long tenantId) {
        Long total = mapper.selectCount(searchScope(escapedKeyword, tenantId));
        return total == null ? 0 : total;
    }

    public List<Tenant> search(String escapedKeyword, long tenantId, int page, int pageSize) {
        LambdaQueryWrapper<Tenant> wrapper = searchScope(escapedKeyword, tenantId)
                .orderByDesc(Tenant::getCreatedAt);
        // page<=0 是"不分页"语义（拉全量）；分页时 LIMIT/OFFSET 交给分页插件按方言生成
        return page > 0 && pageSize > 0
                ? mapper.selectList(PageRequests.range(page, pageSize), wrapper)
                : mapper.selectList(wrapper);
    }

    /**
     * 搜索条件：tenant_id&gt;0 且 keyword 非空 → (id=? OR name LIKE OR description LIKE)；
     * 仅 tenant_id → id=?；仅 keyword → name/description LIKE。
     *
     * <p>关键字由调用方先过 LIKE 转义（{@code \ % _} 转义）。</p>
     */
    private static LambdaQueryWrapper<Tenant> searchScope(String escapedKeyword, long tenantId) {
        String kw = escapedKeyword == null ? "" : escapedKeyword;
        LambdaQueryWrapper<Tenant> wrapper = new LambdaQueryWrapper<Tenant>()
                .isNull(Tenant::getDeletedAt);
        if (tenantId > 0 && !kw.isEmpty()) {
            final long id = tenantId;
            wrapper.and(w -> w.eq(Tenant::getId, id)
                    .or().like(Tenant::getName, kw)
                    .or().like(Tenant::getDescription, kw));
        } else if (tenantId > 0) {
            wrapper.eq(Tenant::getId, tenantId);
        } else if (!kw.isEmpty()) {
            wrapper.and(w -> w.like(Tenant::getName, kw)
                    .or().like(Tenant::getDescription, kw));
        }
        return wrapper;
    }

    public void insert(Tenant tenant) {
        mapper.insert(tenant);
    }

    /** 全表配额更新（管理员运维；FullTableWriteGuard 已登记）。 */
    public int applyDefaultStorageQuota(long quotaBytes) {
        return mapper.applyDefaultStorageQuota(quotaBytes);
    }

    /** 存储用量增减（GREATEST 夹 0）；配额读写都在租户属主域。 */
    public void adjustStorageUsed(long tenantId, long delta, OffsetDateTime now) {
        mapper.adjustStorageUsed(tenantId, delta, now);
    }

    public void updateById(Tenant tenant) {
        mapper.updateById(tenant);
    }

    public void deleteById(long id) {
        mapper.deleteById(id);
    }

    public void softDeleteById(long id, OffsetDateTime now) {
        mapper.update(null, new LambdaUpdateWrapper<Tenant>()
                .eq(Tenant::getId, id)
                .isNull(Tenant::getDeletedAt)
                .set(Tenant::getDeletedAt, now));
    }
}
