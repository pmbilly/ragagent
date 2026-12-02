package com.ragagent.memory.service.write;

import com.ragagent.framework.tenant.TenantContext;
import java.util.Set;

/**
 * 记忆写入的主体门禁：**匿名 embed 会话不写记忆**。
 *
 * <h2>为什么需要它</h2>
 * <p>挂件的匿名访客主体是渠道级共享的 {@code embed_channel:<tenant>:<channel>}——同一渠道所有
 * 未登录访客共用一个记忆空间。若允许它写入，访客 A 的偏好会被注入访客 B 的回答里。
 * 匿名会话因此不产生记忆；客户 {@code identify} 之后主体变成 {@code customer:<id>}，才写。</p>
 *
 * <h2>为什么是白名单而不是黑名单</h2>
 * <p>新增主体类型时，"默认允许写记忆"是更危险的失败方向（又一个共享空间）。白名单让新类型
 * 默认不写，需要时再显式加进来。</p>
 */
public final class MemoryWriteGate {

    private MemoryWriteGate() {
    }

    /** 允许写入记忆的主体类型。 */
    private static final Set<String> WRITABLE = Set.of(
            TenantContext.PrincipalTypes.WEB_USER,
            TenantContext.PrincipalTypes.IM_USER,
            TenantContext.PrincipalTypes.API_EXTERNAL_USER,
            TenantContext.PrincipalTypes.CUSTOMER);

    /** 匿名 embed 主体：仅在携带登录客户身份（EmbedIdentity.customerId）时放行。 */
    private static final Set<String> EMBED_TYPES = Set.of(
            TenantContext.PrincipalTypes.EMBED_CHANNEL,
            TenantContext.PrincipalTypes.EMBED_SESSION,
            TenantContext.PrincipalTypes.EMBED_VISITOR);

    /** 当前请求主体是否允许写入记忆。 */
    public static boolean allows(TenantContext.Principal principal) {
        if (principal == null) {
            return false;
        }
        if (WRITABLE.contains(principal.type())) {
            return true;
        }
        return EMBED_TYPES.contains(principal.type())
                && !TenantContext.currentEmbedCustomerId().isEmpty();
    }
}
