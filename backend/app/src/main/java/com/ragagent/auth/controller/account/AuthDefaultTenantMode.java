package com.ragagent.auth.controller.account;

import com.ragagent.auth.api.SystemSettingGateway;
import com.ragagent.auth.service.account.UserService;

/**
 * 默认租户模式解析：DB system_settings > ENV > cfg（cfg 兜底 create_personal）。
 *
 * <p>注册（{@code AuthController#register}）与 OIDC 自动 provisioning
 * （{@code AuthOidcController}）走同一解析，二者对「新用户落在什么空间」
 * 不能有分歧。</p>
 */
final class AuthDefaultTenantMode {

    private AuthDefaultTenantMode() {
    }

    static String resolve(SystemSettingGateway settingService) {
        String mode = settingService.getString("auth.default_tenant_mode",
                "RAGAGENT_AUTH_DEFAULT_TENANT_MODE", "create_personal");
        return "tenantless".equals(mode)
                ? UserService.PROVISIONING_TENANTLESS : UserService.PROVISIONING_CREATE_PERSONAL;
    }
}
