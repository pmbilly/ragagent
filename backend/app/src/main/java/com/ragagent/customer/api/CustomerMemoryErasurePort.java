package com.ragagent.customer.api;

/**
 * 客户记忆擦除端口：删除客户时由记忆域实现「把这个客户的主体数据清空」。
 *
 * <p>放在客户域的 {@code api} 包，是因为删除动作由客户管理面发起、语义属于客户生命周期；
 * 实现落在记忆域（{@code memory.adapter}），两端都不直接依赖对方实现包——
 * 隔离守卫 M1/M2 允许的唯一跨域面就是这里。</p>
 */
public interface CustomerMemoryErasurePort {

    /**
     * 清空该客户的全部记忆数据（条目、主题、文档亲和度、主体行）。
     *
     * @param tenantId   租户
     * @param customerId 客户 id
     * @return 删除的记忆条目数（0 表示本来就没有）
     */
    long eraseAll(long tenantId, String customerId);
}
