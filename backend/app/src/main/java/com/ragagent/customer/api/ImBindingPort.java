package com.ragagent.customer.api;

import java.time.OffsetDateTime;

/**
 * IM 账号 ↔ 客户档案绑定端口：绑定码签发/消费、绑定解析/解绑。
 *
 * <p>表与实现都在客户域；渠道域只经本契约，不触碰绑定表。</p>
 */
public interface ImBindingPort {

    /** 签发结果：明文码只回显这一次，库存 HMAC。 */
    record IssuedCode(String code, OffsetDateTime expiresAt) {
    }

    /** 绑定结果状态码：{@code ok} / {@code not_found} / {@code expired} / {@code used} / {@code already_bound}。 */
    record BindResult(String status) {

        public static final String OK = "ok";
        public static final String NOT_FOUND = "not_found";
        public static final String EXPIRED = "expired";
        public static final String USED = "used";
        public static final String ALREADY_BOUND = "already_bound";

        public boolean ok() {
            return OK.equals(status);
        }
    }

    /** 当前租户下该 IM 账号绑定的 customerId；未绑定返回空串。 */
    String resolveCustomerId(long tenantId, String platform, String openId);

    /** 用绑定码建立绑定（一次使用、10 分钟过期、跨租户不可见）。 */
    BindResult bind(long tenantId, String platform, String openId, String code);

    /** 为客户签发 6 位绑定码（签发新码会作废该客户未使用的旧码）。 */
    IssuedCode issueCode(long tenantId, long customerId);

    /** 解绑（软删；只删属于该客户的绑定）。 */
    void unbind(long tenantId, long customerId, String platform, String openId);
}
