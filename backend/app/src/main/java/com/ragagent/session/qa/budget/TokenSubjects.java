package com.ragagent.session.qa.budget;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;

/**
 * 预算记账主体：与 memory 主体同构（覆盖匿名流量）。
 *
 * <table>
 *   <caption>主体命名</caption>
 *   <tr><th>调用面</th><th>subject_key</th></tr>
 *   <tr><td>匿名访客</td><td>{@code visitor:<channelId>:<visitorId>}</td></tr>
 *   <tr><td>登录客户</td><td>{@code customer:<customerId>}</td></tr>
 *   <tr><td>IM 未绑定</td><td>{@code im_user:<platform>:<openid>}</td></tr>
 *   <tr><td>IM 已绑定</td><td>CUSTOMER 主体 → {@code customer:<id>}</td></tr>
 *   <tr><td>后台任务 / 系统调用</td><td>空串（只计租户维度）</td></tr>
 * </table>
 */
final class TokenSubjects {

    private TokenSubjects() {
    }

    /** 主体键 + 可选客户 id（管理面按客户聚合用）。 */
    record Subject(String key, Long customerId) {

        static Subject none() {
            return new Subject("", null);
        }
    }

    /** 从请求上下文推导预算主体。 */
    static Subject current() {
        TenantContext.Principal principal = TenantContext.currentPrincipal();
        if (principal == null || principal.type() == null || principal.id() == null) {
            return Subject.none();
        }
        String type = principal.type();
        if (TenantContext.PrincipalTypes.CUSTOMER.equals(type)) {
            return customer(principal.id());
        }
        if (isEmbed(type)) {
            String embedCustomer = TenantContext.currentEmbedCustomerId();
            if (!embedCustomer.isEmpty()) {
                return customer(embedCustomer);
            }
            String visitor = TenantContext.currentEmbedVisitorId();
            String channelId = channelIdOf(principal.id());
            if (!visitor.isEmpty() && !channelId.isEmpty()) {
                return new Subject("visitor:" + channelId + ":" + visitor, null);
            }
            return Subject.none();
        }
        if (TenantContext.PrincipalTypes.IM_USER.equals(type)) {
            return new Subject("im_user:" + principal.id().trim(), null);
        }
        if (TenantContext.PrincipalTypes.WEB_USER.equals(type)) {
            return new Subject("web_user:" + principal.id().trim(), null);
        }
        return Subject.none();
    }

    private static Subject customer(String rawId) {
        String id = rawId == null ? "" : rawId.trim();
        if (id.isEmpty()) {
            return Subject.none();
        }
        Long numeric = numericIdOrNull(id);
        return new Subject("customer:" + id, numeric);
    }

    private static Long numericIdOrNull(String id) {
        try {
            return IdCodec.optional(id, "customerId");
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** embed 主体 id 形如 {@code tenantId:channelId[:sessionId]}；取第二段。 */
    private static String channelIdOf(String principalId) {
        String[] parts = principalId.split(":");
        return parts.length >= 2 ? parts[1].trim() : "";
    }

    private static boolean isEmbed(String type) {
        return TenantContext.PrincipalTypes.EMBED_CHANNEL.equals(type)
                || TenantContext.PrincipalTypes.EMBED_SESSION.equals(type)
                || TenantContext.PrincipalTypes.EMBED_VISITOR.equals(type);
    }
}
