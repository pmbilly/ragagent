package com.ragagent.auth.apikey;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.auth.apikey.controller.filter.AllowFileServeAPIKeyInterceptor;
import com.ragagent.auth.apikey.controller.filter.DenyAPIKeyPrincipalInterceptor;
import com.ragagent.config.route.APIKeyRouteAuthorizer;
import com.ragagent.config.route.APIKeyRoutePolicy;
import com.ragagent.config.route.RoutePolicyInterceptor;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.tenant.APIKeyCapability;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * API-Key 门禁的行为测试。
 *
 * <p>直接驱动 {@link HandlerInterceptor}：{@code preHandle} 的时序为
 * 路由已确定、handler 未执行；{@code HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE}
 * 在这里手工注入，充当路由模板路径。</p>
 */
class APIKeyGateTest {

    @org.junit.jupiter.api.BeforeAll
    static void installRenderer() {
        com.ragagent.framework.error.CodeCache.register(
                com.ragagent.auth.api.AuthCode.class,
                com.ragagent.auth.api.AuthCode.values());
        com.ragagent.framework.web.error.StaticErrorRenderer.install(
                com.ragagent.fixtures.ErrorHandlerTestFixtures.renderer(),
                new com.ragagent.framework.web.error.ErrorLocaleResolver());
    }


    @AfterEach
    void clearScope() {
        APIKeyScopeContext.clear();
    }

    private static APIKeyRouteAuthorizer newTestAuthorizer() {
        APIKeyRouteAuthorizer a = new APIKeyRouteAuthorizer();
        a.register("GET", "/api/open/v1/auth/me", APIKeyRoutePolicy.any());
        a.register("POST", "/api/open/v1/knowledge-bases/:id/knowledge/file",
                APIKeyRoutePolicy.fullAccess().withCapability(APIKeyCapability.INGEST));
        a.register("GET", "/api/open/v1/models",
                APIKeyRoutePolicy.fullAccess().withCapability(APIKeyCapability.MANAGE_MODELS));
        a.register("PUT", "/api/open/v1/tenants/:id/members",
                APIKeyRoutePolicy.fullAccess().withCapability(APIKeyCapability.MANAGE_TENANT_SETTINGS));
        return a;
    }

    /**
     * scope 为 null 表示 JWT 主体。
     *
     * @return 是否被放行（未进拦截器视为放行）
     */
    /** 把独立 authorizer 的策略复制进统一拦截器（RoutePolicyInterceptor 内部持有自己的 authorizer 实例）。 */
    private static RoutePolicyInterceptor interceptorWith(APIKeyRouteAuthorizer source) {
        RoutePolicyInterceptor interceptor = new RoutePolicyInterceptor(new TenantProperties(true, true, 10));
        source.snapshot().forEach((method, byPath) ->
                byPath.forEach((path, policy) -> interceptor.register(method, path, policy)));
        return interceptor;
    }

    private static boolean runGate(APIKeyRouteAuthorizer authorizer, TenantAPIKeyScope scope,
                                   String method, String pattern) throws Exception {
        if (scope != null) {
            APIKeyScopeContext.set(scope);
        }
        MockHttpServletRequest request = new MockHttpServletRequest(method, concretePath(pattern));
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern);
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptorWith(authorizer).preHandle(request, response, new Object());
        return allowed && response.getStatus() == 200;
    }

    /** 把模板参数换成字面量。 */
    private static String concretePath(String template) {
        return switch (template) {
            case "/api/open/v1/knowledge-bases/:id/knowledge/file" -> "/api/open/v1/knowledge-bases/kb-1/knowledge/file";
            case "/api/open/v1/tenants/:id/members" -> "/api/open/v1/tenants/1/members";
            default -> template;
        };
    }

    @Test
    void gateJwtPassesThrough() throws Exception {
        // 无 scope = JWT 主体 → 永远放行，哪怕路由要求 full access
        assertThat(runGate(newTestAuthorizer(), null, "GET", "/api/open/v1/models")).isTrue();
    }

    @Test
    void gateDefaultDeny() throws Exception {
        // 未声明的路由对 full-access Key 也 default-deny
        APIKeyRouteAuthorizer a = newTestAuthorizer();
        APIKeyScopeContext.set(
                new TenantAPIKeyScope(0L, "tenant", true, null, null));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/admin/v1/agents");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/admin/v1/agents");
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptorWith(a).preHandle(request, response, new Object());
        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString())
                .isEqualTo("{\"error\":\"Forbidden: API key scope does not allow this operation\"}");
    }

    @Test
    void gateAnyPolicyAllowsScopedKey() throws Exception {
        assertThat(runGate(newTestAuthorizer(), TenantAPIKeyScope.empty(), "GET", "/api/open/v1/auth/me"))
                .isTrue();
    }

    @Test
    void gateFullAccessAndCapabilityPolicies() throws Exception {
        APIKeyRouteAuthorizer a = newTestAuthorizer();
        TenantAPIKeyScope scoped = TenantAPIKeyScope.empty();
        TenantAPIKeyScope full = new TenantAPIKeyScope(0L, "tenant", true, null, null);
        TenantAPIKeyScope ingest = new TenantAPIKeyScope(0L, "tenant", false, null, List.of("ingest"));
        TenantAPIKeyScope models = new TenantAPIKeyScope(0L, "tenant", false, null, List.of("manage_models"));

        // 普通 scoped Key 不能写内容
        assertThat(runGate(a, scoped, "POST", "/api/open/v1/knowledge-bases/:id/knowledge/file")).isFalse();
        // full-access Key 能写
        assertThat(runGate(a, full, "POST", "/api/open/v1/knowledge-bases/:id/knowledge/file")).isTrue();
        // ingest 能力能写
        assertThat(runGate(a, ingest, "POST", "/api/open/v1/knowledge-bases/:id/knowledge/file")).isTrue();
        // 但 ingest 读不了模型管理路由
        assertThat(runGate(a, ingest, "GET", "/api/open/v1/models")).isFalse();
        // manage_models 能读
        assertThat(runGate(a, models, "GET", "/api/open/v1/models")).isTrue();
    }

    @Test
    void gateAnyOfCapabilities() throws Exception {
        APIKeyRouteAuthorizer a = new APIKeyRouteAuthorizer();
        a.register("POST", "/api/v1/sessions",
                APIKeyRoutePolicy.fullAccess().withCapability(APIKeyCapability.CHAT));
        a.register("GET", "/api/open/v1/agents", APIKeyRoutePolicy.fullAccess()
                .withCapability(APIKeyCapability.CHAT)
                .withCapability(APIKeyCapability.MANAGE_AGENTS));
        a.register("POST", "/api/open/v1/agents",
                APIKeyRoutePolicy.fullAccess().withCapability(APIKeyCapability.MANAGE_AGENTS));
        a.register("DELETE", "/api/open/v1/knowledge-bases/:id",
                APIKeyRoutePolicy.fullAccess().withCapability(APIKeyCapability.MANAGE_KBS));

        TenantAPIKeyScope chat = new TenantAPIKeyScope(0L, "tenant", false, null, List.of("chat"));
        TenantAPIKeyScope manage = new TenantAPIKeyScope(0L, "tenant", false, null, List.of("manage_agents"));
        TenantAPIKeyScope manageKbs = new TenantAPIKeyScope(0L, "tenant", false, null, List.of("manage_kbs"));

        // any-of：任一能力满足即可
        assertThat(runGate(a, chat, "GET", "/api/open/v1/agents")).isTrue();
        assertThat(runGate(a, manage, "GET", "/api/open/v1/agents")).isTrue();
        // 只有 manage_agents 能编排 agent
        assertThat(runGate(a, chat, "POST", "/api/open/v1/agents")).isFalse();
        assertThat(runGate(a, manage, "POST", "/api/open/v1/agents")).isTrue();
        // 只有 manage_kbs 能管知识库元数据/配置
        assertThat(runGate(a, manage, "DELETE", "/api/open/v1/knowledge-bases/:id")).isFalse();
        assertThat(runGate(a, manageKbs, "DELETE", "/api/open/v1/knowledge-bases/:id")).isTrue();
    }

    @Test
    void gateKbScopeDoesNotBlockDataPlane() throws Exception {
        // KB 受限的 Key **不**被门禁拦住（白名单由下游 KBAccess/handler 判定）
        TenantAPIKeyScope restricted = new TenantAPIKeyScope(
                0L, "tenant", false, List.of("kb-1"), List.of("ingest"));
        assertThat(runGate(newTestAuthorizer(), restricted, "POST",
                "/api/open/v1/knowledge-bases/:id/knowledge/file")).isTrue();
    }

    @Test
    void gatePlatformOnlyPolicyRejectsTenantKeyBeforeFullAccess() throws Exception {
        // 平台专用策略在 open 组验证（admin 组对 Key 主体一律 403，策略无从生效）
        APIKeyRouteAuthorizer a = new APIKeyRouteAuthorizer();
        a.register("GET", "/api/open/v1/tenants/1/members",
                APIKeyRoutePolicy.platform(APIKeyCapability.MANAGE_MEMBERS));
        TenantAPIKeyScope tenantFull = new TenantAPIKeyScope(0L, "tenant", true, null, null);
        TenantAPIKeyScope platform = new TenantAPIKeyScope(
                0L, "platform", false, null, List.of(APIKeyCapability.MANAGE_MEMBERS));
        assertThat(runGate(a, tenantFull, "GET", "/api/open/v1/tenants/1/members")).isFalse();
        assertThat(runGate(a, platform, "GET", "/api/open/v1/tenants/1/members")).isTrue();

        // 平台专用但**没写明能力** → fail closed（哪怕 Key 自称 full access）
        APIKeyRouteAuthorizer withoutCapability = new APIKeyRouteAuthorizer();
        withoutCapability.register("GET", "/api/open/v1/tenants/1/unsafe",
                new APIKeyRoutePolicy(true, false, List.of()));
        TenantAPIKeyScope corruptPlatformFull = new TenantAPIKeyScope(0L, "platform", true, null, null);
        assertThat(runGate(withoutCapability, corruptPlatformFull, "GET", "/api/open/v1/tenants/1/unsafe"))
                .isFalse();
        // admin 组：即使登记了平台策略，Key 主体仍 403（组边界优先）
        APIKeyRouteAuthorizer adminPolicy = new APIKeyRouteAuthorizer();
        adminPolicy.register("GET", "/api/admin/v1/system/admin/settings",
                APIKeyRoutePolicy.platform(APIKeyCapability.SYSTEM_SETTINGS_READ));
        assertThat(runGate(adminPolicy, platform, "GET", "/api/admin/v1/system/admin/settings")).isFalse();
    }

    // ── DenyAPIKeyPrincipal ──

    private static boolean runDenyAPIKey(TenantAPIKeyScope scope) throws Exception {
        if (scope != null) {
            APIKeyScopeContext.set(scope);
        }
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/v1/files/presigned-preview");
        MockHttpServletResponse response = new MockHttpServletResponse();
        return new DenyAPIKeyPrincipalInterceptor().preHandle(request, response, new Object())
                && response.getStatus() == 200;
    }

    @Test
    void denyApiKeyPrincipalBlocksApiKeys() throws Exception {
        // 连 full-access Key 都被直接拒绝
        assertThat(runDenyAPIKey(new TenantAPIKeyScope(0L, "tenant", true, null, null))).isFalse();
    }

    @Test
    void denyApiKeyPrincipalAllowsJwt() throws Exception {
        assertThat(runDenyAPIKey(null)).isTrue();
    }

    // ── AllowFileServeAPIKey ──

    private static boolean runAllowFileServe(TenantAPIKeyScope scope) throws Exception {
        if (scope != null) {
            APIKeyScopeContext.set(scope);
        }
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/files");
        MockHttpServletResponse response = new MockHttpServletResponse();
        return new AllowFileServeAPIKeyInterceptor().preHandle(request, response, new Object())
                && response.getStatus() == 200;
    }

    @Test
    void allowFileServeApiKey() throws Exception {
        // JWT 直通
        assertThat(runAllowFileServe(null)).isTrue();
        // full access 直通
        assertThat(runAllowFileServe(new TenantAPIKeyScope(0L, "tenant", true, null, null))).isTrue();
        // 租户级 retrieve（不受 KB 限制）直通
        assertThat(runAllowFileServe(new TenantAPIKeyScope(
                0L, "tenant", false, null, List.of(APIKeyCapability.RETRIEVE)))).isTrue();
        // KB 受限的 retrieve **拒绝**（路径里没有 KB id 可校验白名单）
        assertThat(runAllowFileServe(new TenantAPIKeyScope(
                0L, "tenant", false, List.of("kb-1"), List.of(APIKeyCapability.RETRIEVE)))).isFalse();
        // 非 retrieve 能力拒绝
        assertThat(runAllowFileServe(new TenantAPIKeyScope(
                0L, "tenant", false, null, List.of(APIKeyCapability.CHAT)))).isFalse();
    }

    @Test
    void allowFileServeDenialBodyMatchesGo() throws Exception {
        APIKeyScopeContext.set(
                new TenantAPIKeyScope(0L, "tenant", false, List.of("kb-1"), null));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/files");
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerInterceptor interceptor = new AllowFileServeAPIKeyInterceptor();
        assertThat(interceptor.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).isEqualTo(
                "{\"error\":\"Forbidden: API key scope does not allow this operation\"}");
    }
}
