package com.ragagent.customer.api;

/**
 * 客户档案落库端口：宿主身份 → customerId（跨域只走本契约）。
 */
public interface CustomerAccountPort {

    /**
     * 宿主传入的身份事实（已验签；字段原样携带，归一化在客户域完成）。
     *
     * <p>{@code issuer} 空串 = 未声明，调用方按 {@code tenant:<tenantId>} 处理；
     * {@code phone} 与 {@code phoneCountryCode} 必须成对出现，缺一按缺失处理；
     * {@code email} 可选。</p>
     */
    record HostIdentity(String issuer, String subject, String displayName, String avatar,
                        String phoneCountryCode, String phone, String email) {
    }

    /**
     * 按宿主身份确保客户档案存在。
     *
     * @param tenantId 渠道所属租户
     * @param identity 宿主身份事实（subject 必填）
     * @return customerId
     */
    String ensure(long tenantId, HostIdentity identity);

    /**
     * 读客户展示档案（display name / avatar；仅挂件身份自读用，管理面不经过本端口）。
     * 不存在返回 {@code null}。
     */
    CustomerProfile findProfile(long tenantId, String customerId);

    /** 客户是否处于启用状态（会话/改归入口的停用检查）；客户不存在视为未启用。 */
    boolean isActive(long tenantId, String customerId);

    /**
     * 客户自助注销（平台级）：删除该自然人全部租户数据并留痕。
     *
     * <p>当前由挂件身份位预留（默认关闭）；客户不存在抛 {@link CustomerNotFoundException}。</p>
     */
    SelfDeleteResult deleteSelf(long tenantId, String customerId, String reason);

    /** 客户已被管理面停用：宿主必须先解禁，换票/改归一律 403。 */
    class CustomerDisabledException extends RuntimeException {

        public CustomerDisabledException(String customerId) {
            super("customer disabled: " + customerId);
        }
    }

    /** 自助注销时客户档案已不存在。 */
    class CustomerNotFoundException extends RuntimeException {

        public CustomerNotFoundException(String customerId) {
            super("customer not found: " + customerId);
        }
    }

    /** 自助注销结果。 */
    record SelfDeleteResult(boolean alreadyDeleted, int tenantsAffected,
                            long memoriesErased, int sessionsDeleted) {
    }

    /** 客户展示档案的只读视图。 */
    record CustomerProfile(String displayName, String avatar) {
    }
}
