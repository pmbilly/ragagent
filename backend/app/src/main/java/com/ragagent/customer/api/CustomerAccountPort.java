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

    /**
     * 读客户展示档案（display name / avatar；仅挂件身份自读用，管理面不经过本端口）。
     * 不存在返回 {@code null}。
     */
    CustomerProfile findProfile(long tenantId, String customerId);

    /** 客户是否处于启用状态（会话/改归入口的停用检查）；客户不存在视为未启用。 */
    boolean isActive(long tenantId, String customerId);

    /** 客户已被管理面停用：宿主必须先解禁，换票/改归一律 403。 */
    class CustomerDisabledException extends RuntimeException {

        public CustomerDisabledException(String customerId) {
            super("customer disabled: " + customerId);
        }
    }

    /** 客户展示档案的只读视图。 */
    record CustomerProfile(String displayName, String avatar) {
    }
}
