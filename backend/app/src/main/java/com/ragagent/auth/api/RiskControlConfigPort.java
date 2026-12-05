package com.ragagent.auth.api;

/**
 * 平台风控预算配置端口：读取租户生效值 / 写入租户覆盖。
 *
 * <p>实现留在 auth（租户配置属主）；session 的预检与平台管理面只经本契约。</p>
 */
public interface RiskControlConfigPort {

    /** 租户生效配置（租户覆盖 → 全局默认）。 */
    RiskControlConfig resolve(long tenantId);

    /** 租户是否存在（管理面读写前的存在性判定）。 */
    boolean exists(long tenantId);

    /**
     * 写入租户覆盖（全量替换该列；0 = 不限）。租户不存在抛 404 语义由实现决定。
     */
    void update(long tenantId, RiskControlConfig config);
}
