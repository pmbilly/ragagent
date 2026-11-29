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
    }
}
