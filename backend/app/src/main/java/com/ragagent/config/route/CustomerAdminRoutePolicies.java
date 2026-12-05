package com.ragagent.config.route;

import com.ragagent.framework.tenant.TenantRole;

/**
 * 客户管理面的路由策略：只到账号维度（列表 / 详情 / 启停与配额）。
 *
 * <p>单独成类是为了让 {@link RbacRoutePolicies} 不越过 600 行棘轮；语义上仍属同一次注册。</p>
 */
final class CustomerAdminRoutePolicies {

    private CustomerAdminRoutePolicies() {
    }

    static void register(RoutePolicyInterceptor rbac) {
        rbac.addRule("GET", "/api/admin/v1/customers", TenantRole.ADMIN, false);
        rbac.addRule("GET", "/api/admin/v1/customers/*", TenantRole.ADMIN, false);
        rbac.addRule("PUT", "/api/admin/v1/customers/*", TenantRole.ADMIN, false);
        rbac.addRule("DELETE", "/api/admin/v1/customers/*", TenantRole.ADMIN, false);
        // IM 绑定：签发绑定码 / 解绑（跨段路径，放在 /customers/* 之后不影响首命中）
        rbac.addRule("POST", "/api/admin/v1/customers/*/im-bindings/code", TenantRole.ADMIN, false);
        rbac.addRule("DELETE", "/api/admin/v1/customers/*/im-bindings/*/*", TenantRole.ADMIN, false);

        // 平台风控：护照查询与启停（仅系统管理员，租户角色再高也不放行）
        rbac.addSystemAdminRule("GET", "/api/admin/v1/system/passports");
        rbac.addSystemAdminRule("PUT", "/api/admin/v1/system/passports/*/status");
        // 平台风控：租户预算读写
        rbac.addSystemAdminRule("GET", "/api/admin/v1/system/risk-control/tenants/*");
        rbac.addSystemAdminRule("PUT", "/api/admin/v1/system/risk-control/tenants/*");
    }
}
