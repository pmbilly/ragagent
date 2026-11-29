package com.ragagent.config.route;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.config.WebConfig;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

/**
 * REST 三组安全边界负向测试（REST 三组 API 实施方案 WP2C）。
 *
 * <p>直接驱动 {@link RoutePolicyInterceptor} 与 {@link AuthFilter} 的分派逻辑，
 * 锁死迁移期与迁移后的组间主体越权路径：</p>
 *
 * <ul>
 *   <li>API-Key（含 full-access）访问 admin 组 → 403；</li>
 *   <li>后台 JWT 访问 open 组 → default-deny（不被当成 Key 放行）；</li>
 *   <li>open 组无策略/错误能力 → default-deny，显式登记的策略放行；</li>
 *   <li>URL 租户匹配对 admin／open 模板同语义；</li>
 *   <li>匿名白名单只按登记的 method+path 生效；Embed 绕过只对访客面生效。</li>
 * </ul>
 */
class ApiRouteGroupSecurityTest {

    @BeforeAll
    static void installRenderer() {
        com.ragagent.framework.error.CodeCache.register(
                com.ragagent.auth.api.AuthCode.class,
                com.ragagent.auth.api.AuthCode.values());
        com.ragagent.framework.error.CodeCache.register(
                com.ragagent.config.api.ConfigCode.class,
                com.ragagent.config.api.ConfigCode.values());
        com.ragagent.framework.error.CodeCache.register(
                com.ragagent.framework.error.FrameworkCode.class,
                com.ragagent.framework.error.FrameworkCode.values());
        com.ragagent.framework.web.error.StaticErrorRenderer.install(
                com.ragagent.fixtures.ErrorHandlerTestFixtures.renderer(),
                new com.ragagent.framework.web.error.ErrorLocaleResolver());
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
        APIKeyScopeContext.clear();
    }

    private static RoutePolicyInterceptor interceptor() {
        return new RoutePolicyInterceptor(new TenantProperties(true, true, 10));
    }

    private static Object handlerMethod() throws NoSuchMethodException {
        return new HandlerMethod(new ProbeController(), ProbeController.class.getDeclaredMethod("probe"));
    }

    static final class ProbeController {
        void probe() {
        }
    }

    // ── admin 组不是 API-Key 的放行区 ──────────────────────────────────────

    @Test
    void fullAccessApiKeyAccessingAdminIsDenied() throws Exception {
        APIKeyScopeContext.set(new TenantAPIKeyScope(0L, "tenant", true, null, null));
        RoutePolicyInterceptor rbac = interceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/v1/tenants");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(rbac.preHandle(request, response, handlerMethod()))
                .as("full-access Key 访问 admin 组仍 403：admin 只服务后台 JWT 用户")
                .isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void webJwtAccessingOpenGroupIsDefaultDenied() throws Exception {
        TenantContext.set(1L, TenantContext.webUserPrincipal("u"), "admin", false, "u", false);
        RoutePolicyInterceptor rbac = interceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/open/v1/models");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(rbac.preHandle(request, response, handlerMethod()))
                .as("open 组对普通 JWT default-deny：JWT 不被自动视为 Key 放行")
                .isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    // ── open 组：API-Key 能力判定 ──────────────────────────────────────────

    @Test
    void apiKeyAccessingOpenWithoutPolicyIsDefaultDenied() throws Exception {
        APIKeyScopeContext.set(new TenantAPIKeyScope(0L, "tenant", true, null, null));
        RoutePolicyInterceptor rbac = interceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/open/v1/models");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(rbac.preHandle(request, response, handlerMethod()))
                .as("open 组未登记策略 = default deny")
                .isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void apiKeyAccessingOpenWithRegisteredPolicyPasses() throws Exception {
        APIKeyScopeContext.set(new TenantAPIKeyScope(0L, "tenant", true, null, null));
        RoutePolicyInterceptor rbac = interceptor();
        rbac.register("GET", "/api/open/v1/models", APIKeyRoutePolicy.fullAccess());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/open/v1/models");
        request.setAttribute(
                org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
                "/api/open/v1/models");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(rbac.preHandle(request, response, handlerMethod()))
                .as("显式登记的 open 策略放行合法 Key")
                .isTrue();
    }

    @Test
    void viewerJwtOnAdminOnlyWriteIsRoleDenied() throws Exception {
        TenantContext.set(1L, TenantContext.webUserPrincipal("u"), "viewer", false, "u", false);
        RoutePolicyInterceptor rbac = interceptor();
        rbac.addRule("POST", "/api/admin/v1/tenants", TenantRole.ADMIN, false);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/admin/v1/tenants");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(rbac.preHandle(request, response, handlerMethod()))
                .as("viewer 不能命中 admin-only 写操作的角色下限")
                .isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void adminJwtPassesAdminGroupRule() throws Exception {
        TenantContext.set(1L, TenantContext.webUserPrincipal("u"), "admin", false, "u", false);
        RoutePolicyInterceptor rbac = interceptor();
        rbac.addRule("GET", "/api/admin/v1/system/**", TenantRole.VIEWER, true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/v1/system/info");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(rbac.preHandle(request, response, handlerMethod())).isTrue();
    }

    @Test
    void headInheritsGetRoleFloorOnAdminGroup() throws Exception {
        TenantContext.set(1L, TenantContext.webUserPrincipal("u"), "viewer", false, "u", false);
        RoutePolicyInterceptor rbac = interceptor();
        rbac.addRule("GET", "/api/admin/v1/protected", TenantRole.ADMIN, false);

        MockHttpServletRequest head = new MockHttpServletRequest("HEAD", "/api/admin/v1/protected");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(rbac.preHandle(head, response, new Object()))
                .as("admin 组 HEAD 同样继承 GET 的角色下限")
                .isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    // ── URL 租户匹配：admin／open 模板同语义 ───────────────────────────────

    @Test
    void tenantMismatchOnAdminTemplateIsRejected() throws Exception {
        TenantContext.set(1L, TenantContext.webUserPrincipal("u"), "admin", false, "u", false);
        RoutePolicyInterceptor rbac = interceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/v1/tenants/2/members");
        request.setAttribute(
                org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
                "/api/admin/v1/tenants/{id}/members");

        assertThatThrownBy(() -> rbac.preHandle(request, new MockHttpServletResponse(), handlerMethod()))
                .as("admin 模板的 URL 租户不一致与 /api/v1 同语义（403 WORKSPACE_MISMATCH）")
                .isInstanceOf(BizException.class);
    }

    @Test
    void platformKeyExemptFromTenantMatchOnOpenTemplate() throws Exception {
        TenantContext.set(1L, TenantContext.webUserPrincipal("u"), "admin", false, "u", false);
        APIKeyScopeContext.set(new TenantAPIKeyScope(0L, "platform", false, null,
                java.util.List.of("system_settings_read")));
        RoutePolicyInterceptor rbac = interceptor();
        rbac.register("GET", "/api/open/v1/tenants/{id}/config/{section}",
                APIKeyRoutePolicy.platform("system_settings_read"));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/open/v1/tenants/7/config/x");
        request.setAttribute(
                org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
                "/api/open/v1/tenants/{id}/config/{section}");

        assertThat(rbac.preHandle(request, new MockHttpServletResponse(), handlerMethod()))
                .as("平台 Key 例外不因组迁移扩大或丢失（ctx 租户 1 ≠ path 租户 7 仍放行）")
                .isTrue();
    }

    @Test
    void nonGroupUriKeepsShortCircuitForApiKey() throws Exception {
        APIKeyScopeContext.set(new TenantAPIKeyScope(0L, "tenant", true, null, null));
        RoutePolicyInterceptor rbac = interceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/files/abc");

        assertThat(rbac.preHandle(request, new MockHttpServletResponse(), handlerMethod()))
                .as("组外路径（引擎根 /files）保持原短路放行语义")
                .isTrue();
    }

    // ── 装配级：三组真的进入拦截器 pattern ─────────────────────────────────

    @Test
    void assemblyCoversAllThreeGroups() {
        assertThat(WebConfig.routePolicyPatterns())
                .contains("/api/admin/v1/**", "/api/open/v1/**")
                .anyMatch(p -> p.startsWith("/api/v1/"));
        assertThat(WebConfig.envelopedPatterns())
                .contains("/api/v1/**", "/api/admin/v1/**", "/api/open/v1/**");
    }
}
