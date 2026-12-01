package com.ragagent.knowledge.domain;

import com.ragagent.framework.tenant.TenantContext;

/**
 * 知识域的租户取值助手：调用线程无租户时退化为 {@code 0}。
 *
 * <p>放在 domain 中立面，供各子服务与用例服务共用，避免子服务为取租户而依赖任何门面。</p>
 */
public final class KnowledgeTenants {

    private KnowledgeTenants() {}

    /** 当前租户 id；无租户上下文时为 {@code 0}。 */
    public static long tenantId() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0 : tid;
    }
}
