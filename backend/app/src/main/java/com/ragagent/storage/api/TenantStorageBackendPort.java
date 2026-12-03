package com.ragagent.storage.api;

/**
 * 租户默认存储后端的读/写端口：storage 域声明，auth 实现。
 *
 * <p>{@code tenants.default_storage_backend_id} 归 auth/tenant 侧所有；storage 后端解析
 * 与删除/停用守卫需要该字段，但不应直查 {@code tenants}。端口放在消费方（storage）一侧，
 * 实现留在属主域（auth 的 {@code TenantStorageBackendAdapter}）——auth 已依赖 storage.api，
 * 反向依赖不会形成包环。</p>
 */
public interface TenantStorageBackendPort {

    /** 租户默认存储后端的对外 id；租户不存在或未设置返回 {@code null}。 */
    String defaultBackendId(long tenantId);

    /**
     * 默认后端引用计数：{@code tenants.default_storage_backend_id = backendId} 的租户数。
     *
     * <p>按主键唯一，返回值只会是 0 或 1；保留计数形态与旧 SQL 语义一致。</p>
     */
    int countDefaultBackend(long tenantId, long backendId);

    /** 回写租户默认存储后端（只写该列；后端存在性由调用方先校验）。 */
    void setDefaultBackendId(long tenantId, String backendId);
}
