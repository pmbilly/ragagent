package com.ragagent.framework.tenant;

/**
 * embed 访客请求的会话级身份：浏览器访客 id + 可选登录客户 id。
 *
 * <p>两者随会话票绑定走：匿名票只带 visitorId，客户票（宿主 SSO 换出）还带 customerId。
 * 作为**一个分量**随 {@link TenantContextSnapshot}/{@code TenantScope} 传递——
 * 拆成两个字段会把两处已超参的快照构造器再各加一参（参数数量棘轮）。</p>
 */
public record EmbedIdentity(String visitorId, String customerId) {

    public EmbedIdentity {
        visitorId = visitorId == null ? "" : visitorId;
        customerId = customerId == null ? "" : customerId;
    }

    /** 纯匿名访客（只有浏览器 id）。 */
    public static EmbedIdentity visitor(String visitorId) {
        return new EmbedIdentity(visitorId, "");
    }

    /** 是否已绑定登录客户。 */
    public boolean hasCustomer() {
        return !customerId.isEmpty();
    }

    /** 两者皆空（请求没有 embed 身份，如管理面/IM 请求）。 */
    public boolean isEmpty() {
        return visitorId.isEmpty() && customerId.isEmpty();
    }
}
