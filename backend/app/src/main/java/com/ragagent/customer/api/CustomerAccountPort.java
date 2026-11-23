package com.ragagent.customer.api;

/**
 * 客户档案落库端口：宿主身份 → customerId（跨域只走本契约）。
 */
public interface CustomerAccountPort {

    /**
     * 按宿主身份确保客户档案存在。
     *
     * @param tenantId    渠道所属租户
     * @param subject     宿主域内稳定用户 id（调用方已完成验签）
     * @param displayName 可选展示名
     * @param avatar      可选头像
     * @return customerId
     */
    String ensure(long tenantId, String subject, String displayName, String avatar);
}
