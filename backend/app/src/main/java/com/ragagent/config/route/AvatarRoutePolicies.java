package com.ragagent.config.route;

/**
 * 头像路由：公开读（随机文件名即凭据，`<img>` 带不了认证头）+ 登录者本人上传（POST）/清除。
 *
 * <p>单独成类是为了让 {@link RbacRoutePolicies} 不越过 600 行棘轮；语义上仍属同一次注册。</p>
 */
final class AvatarRoutePolicies {

    private AvatarRoutePolicies() {
    }

    static void register(RoutePolicyInterceptor rbac) {
        rbac.addPublicRule("GET", "/api/v1/avatars/*");
        rbac.addPublicRule("POST", "/api/admin/v1/auth/me/avatar");
        rbac.addPublicRule("DELETE", "/api/admin/v1/auth/me/avatar");
    }
}
