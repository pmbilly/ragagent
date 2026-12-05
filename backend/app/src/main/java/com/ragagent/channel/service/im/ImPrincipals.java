package com.ragagent.channel.service.im;

import com.ragagent.framework.tenant.TenantContext;

/**
 * IM 合成主体的统一构造：{@code im_user:<platform>:<openid>}。
 *
 * <h2>为什么主体必须带 openid</h2>
 * <p>IM 回调没有登录态，主体是服务端合成的。若只按租户合成
 * （{@code im_user:system-<tenantId>}），同租户所有 IM 用户会落进同一个记忆主体，
 * 彼此的长期记忆互相可见——这是隐私缺陷，不是功能取舍。带上平台 openid 后，
 * {@code MemoryScopes} 自然得到 {@code im_user:<platform>:<openid>}，按人隔离。</p>
 *
 * <p>openid 缺失（极少数平台事件）时回落 {@code system-<tenantId>}：主体非空、
 * 可写入，但记忆退化为租户共享——只在不携带用户标识的系统事件上出现。</p>
 */
final class ImPrincipals {

    private ImPrincipals() {
    }

    /** 主体 id：{@code <platform>:<openid>}；openid 为空回落 {@code system-<tenantId>}。 */
    static String subject(String platform, String openId, long tenantId) {
        String id = openId == null ? "" : openId.trim();
        if (id.isEmpty()) {
            return "system-" + tenantId;
        }
        String prefix = platform == null ? "" : platform.trim();
        return prefix.isEmpty() ? id : prefix + ":" + id;
    }

    /**
     * 绑定租户与主体：已绑定客户用 {@code customer:<customerId>}（与 widget/console 客户态同空间），
     * 未绑定按 openid 隔离的 IM 主体。
     */
    static void bind(long tenantId, String platform, String openId, String customerId) {
        if (customerId != null && !customerId.isBlank()) {
            TenantContext.set(tenantId,
                    new TenantContext.Principal(TenantContext.PrincipalTypes.CUSTOMER,
                            customerId.trim()),
                    "viewer", false,
                    TenantContext.PrincipalTypes.CUSTOMER + ":" + customerId.trim(), false);
            return;
        }
        bind(tenantId, platform, openId);
    }

    /** 绑定租户与 IM 主体（viewer 最小权限；userId 与 principal id 同值）。 */
    static void bind(long tenantId, String platform, String openId) {
        String subject = subject(platform, openId, tenantId);
        TenantContext.set(tenantId,
                new TenantContext.Principal(TenantContext.PrincipalTypes.IM_USER, subject),
                "viewer", false, subject, false);
    }
}
