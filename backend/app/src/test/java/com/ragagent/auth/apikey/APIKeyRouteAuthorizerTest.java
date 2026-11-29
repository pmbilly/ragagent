package com.ragagent.auth.apikey;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.config.route.APIKeyRouteAuthorizer;
import com.ragagent.config.route.APIKeyRoutePolicies;
import com.ragagent.config.route.APIKeyRoutePolicy;
import com.ragagent.config.route.RoutePolicyInterceptor;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.tenant.APIKeyCapability;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 策略注册表 / 查表 / 路径归一化的测试。
 *
 * <p>另外覆盖模板转换一环：路由模板（{@code :param} / {@code *wildcard}）
 * 与 Spring pattern（{@code {param}} / {@code {*wildcard}}）的互转——
 * 策略表按既定登记逐字注册，查表用的是 Spring 上报的 best-matching pattern。</p>
 */
class APIKeyRouteAuthorizerTest {

    // ── normalizeRoutePath ──

    @Test
    void normalizeRoutePath() {
        assertThat(APIKeyRouteAuthorizer.normalizeRoutePath("/api/open/v1//models")).isEqualTo("/api/open/v1/models");
        assertThat(APIKeyRouteAuthorizer.normalizeRoutePath("/api/admin/v1/models/")).isEqualTo("/api/admin/v1/models");
        assertThat(APIKeyRouteAuthorizer.normalizeRoutePath("/")).isEqualTo("/");
        assertThat(APIKeyRouteAuthorizer.normalizeRoutePath("/api/v1/agents")).isEqualTo("/api/v1/agents");
        // Java 侧补的 null 归一：null 与空串同归一为空
        assertThat(APIKeyRouteAuthorizer.normalizeRoutePath(null)).isEmpty();
        assertThat(APIKeyRouteAuthorizer.normalizeRoutePath("")).isEmpty();
    }

    @Test
    void registerAndLookupAreNormalized() {
        APIKeyRouteAuthorizer a = new APIKeyRouteAuthorizer();
        a.register("get", "/api/open/v1//models/", APIKeyRoutePolicy.any());
        assertThat(a.isDeclared("GET", "/api/open/v1/models")).isTrue();
        assertThat(a.isDeclared("GET", "/api/open/v1/models/")).isTrue();
        assertThat(a.isDeclared("POST", "/api/open/v1/models")).isFalse();
    }

    // ── gin → Spring 模板转换 ──

    @Test
    void ginPathToSpringPath() {
        assertThat(APIKeyRouteAuthorizer.ginPathToSpringPath(
                "/api/open/v1/knowledge-bases/:id/documents"))
                .isEqualTo("/api/open/v1/knowledge-bases/{id}/documents");
        assertThat(APIKeyRouteAuthorizer.ginPathToSpringPath(
                "/api/v1/knowledgebase/:kb_id/wiki/pages/*slug"))
                .isEqualTo("/api/v1/knowledgebase/{kb_id}/wiki/pages/{*slug}");
        assertThat(APIKeyRouteAuthorizer.ginPathToSpringPath("/api/admin/v1/models"))
                .isEqualTo("/api/admin/v1/models");
        // 幂等：已经是 Spring 形态的不再改写
        assertThat(APIKeyRouteAuthorizer.ginPathToSpringPath("/api/admin/v1/models/{id}"))
                .isEqualTo("/api/admin/v1/models/{id}");
    }

    @Test
    void ginRegisteredPolicyIsFoundBySpringPattern() {
        APIKeyRouteAuthorizer a = new APIKeyRouteAuthorizer();
        a.registerGin("GET", "/api/v1/knowledgebase/:kb_id/wiki/pages/*slug",
                APIKeyRoutePolicy.retrieve(APIKeyRoutePolicy.fullAccess()));
        // 注册用冒号参数模板，查表用 Spring 上报的 pattern —— 两者必须命中同一条
        assertThat(a.isDeclared("GET", "/api/v1/knowledgebase/{kb_id}/wiki/pages/{*slug}")).isTrue();
        assertThat(a.isDeclared("GET", "/api/v1/knowledgebase/{kb_id}/wiki/pages")).isFalse();
    }

    // ── authorize 的判定链 ──

    @Test
    void authorizeChain() {
        APIKeyRouteAuthorizer a = new APIKeyRouteAuthorizer();
        a.register("GET", "/api/admin/v1/system/capabilities", APIKeyRoutePolicy.any());
        a.register("GET", "/api/open/v1/models",
                APIKeyRoutePolicy.manageModels(APIKeyRoutePolicy.fullAccess()));
        a.register("GET", "/api/admin/v1/system/info",
                APIKeyRoutePolicy.platform(APIKeyCapability.SYSTEM_RUNTIME_READ));

        // 未声明 → 拒绝
        assertThat(a.authorize(TenantAPIKeyScope.empty(), "GET", "/api/v1/nope")).isFalse();
        // 声明了空策略 → 任何有效 Key 放行（含 scoped）
        assertThat(a.authorize(TenantAPIKeyScope.empty(), "GET", "/api/admin/v1/system/capabilities")).isTrue();
        // RequireFullAccess + 能力清单：scoped 与 full 都放行，无能力者拒绝
        assertThat(a.authorize(new TenantAPIKeyScope(0L, "tenant", true, null, null),
                "GET", "/api/open/v1/models")).isTrue();
        assertThat(a.authorize(new TenantAPIKeyScope(0L, "tenant", false, null,
                List.of(APIKeyCapability.MANAGE_MODELS)), "GET", "/api/open/v1/models")).isTrue();
        assertThat(a.authorize(new TenantAPIKeyScope(0L, "tenant", false, null,
                List.of(APIKeyCapability.RETRIEVE)), "GET", "/api/open/v1/models")).isFalse();
        // 平台专用：租户 Key（哪怕 full）拒绝；平台 Key 带能力放行
        assertThat(a.authorize(new TenantAPIKeyScope(0L, "tenant", true, null, null),
                "GET", "/api/admin/v1/system/info")).isFalse();
        assertThat(a.authorize(new TenantAPIKeyScope(0L, "platform", false, null,
                List.of(APIKeyCapability.SYSTEM_RUNTIME_READ)), "GET", "/api/admin/v1/system/info")).isTrue();
    }

    @Test
    void withCapabilityAccumulatesAndDedupes() {
        APIKeyRoutePolicy p = APIKeyRoutePolicy.fullAccess()
                .withCapability(APIKeyCapability.CHAT)
                .withCapability(APIKeyCapability.MANAGE_AGENTS)
                .withCapability(APIKeyCapability.CHAT);
        assertThat(p.capabilities()).containsExactly(APIKeyCapability.CHAT, APIKeyCapability.MANAGE_AGENTS);
        assertThat(p.requireFullAccess()).isTrue();
        // 原始策略不被修改（防御性拷贝）
        APIKeyRoutePolicy base = APIKeyRoutePolicy.fullAccess();
        assertThat(base.withCapability("chat").capabilities()).containsExactly("chat");
        assertThat(base.capabilities()).isEmpty();
    }

    // ── 策略表覆盖 ──

    private static APIKeyRouteAuthorizer catalog() {
        RoutePolicyInterceptor interceptor = new RoutePolicyInterceptor(new TenantProperties(true, true, 10));
        APIKeyRoutePolicies.registerAll(interceptor);
        return interceptor.authorizer();
    }

    private static APIKeyRoutePolicy policy(APIKeyRouteAuthorizer a, String method, String path) {
        APIKeyRoutePolicy p = a.lookup(method, path);
        assertThat(p).as("missing API-key policy for %s %s", method, path).isNotNull();
        return p;
    }

    @Test
    void modelRoutesDeclareManageModelsCapability() {
        APIKeyRouteAuthorizer a = catalog();
        for (String[] methodPath : List.of(
                new String[]{"GET", "/api/open/v1/models"},
                new String[]{"POST", "/api/open/v1/models"},
                new String[]{"GET", "/api/open/v1/models/{id}"},
                new String[]{"PUT", "/api/open/v1/models/{id}"},
                new String[]{"DELETE", "/api/open/v1/models/{id}"},
                new String[]{"GET", "/api/open/v1/models/providers"},
                new String[]{"PUT", "/api/open/v1/models/{id}/credentials"},
                new String[]{"DELETE", "/api/open/v1/models/{id}/credentials/{field}"})) {
            APIKeyRoutePolicy p = policy(a, methodPath[0], methodPath[1]);
            assertThat(p.requireFullAccess()).isTrue();
            assertThat(p.hasCapability(APIKeyCapability.MANAGE_MODELS)).isTrue();
        }
    }

    @Test
    void knowledgeRoutesSplitRetrieveIngestAndManageKbs() {
        APIKeyRouteAuthorizer a = catalog();
        // 读路由：retrieve
        for (String[] mp : List.of(
                new String[]{"GET", "/api/open/v1/knowledge-bases"},
                new String[]{"GET", "/api/open/v1/knowledge-bases/{id}"},
                new String[]{"GET", "/api/open/v1/knowledge-bases/{id}/documents"},
                new String[]{"GET", "/api/open/v1/knowledge-items/{id}"},
                new String[]{"GET", "/api/open/v1/knowledge-items/{id}/chunks"})) {
            APIKeyRoutePolicy p = policy(a, mp[0], mp[1]);
            assertThat(p.hasCapability(APIKeyCapability.RETRIEVE)).isTrue();
            assertThat(p.hasCapability(APIKeyCapability.INGEST)).isFalse();
        }
        // 内容写路由：ingest（**不含** manage_kbs）
        for (String[] mp : List.of(
                new String[]{"POST", "/api/open/v1/knowledge-bases/{id}/documents"},
                new String[]{"POST", "/api/open/v1/knowledge-bases/{id}/documents/url"},
                new String[]{"POST", "/api/open/v1/knowledge-bases/{id}/documents/manual"},
                new String[]{"PUT", "/api/open/v1/knowledge-items/{id}/manual"},
                new String[]{"DELETE", "/api/open/v1/knowledge-items/{id}"})) {
            APIKeyRoutePolicy p = policy(a, mp[0], mp[1]);
            assertThat(p.hasCapability(APIKeyCapability.INGEST)).isTrue();
            assertThat(p.hasCapability(APIKeyCapability.MANAGE_KBS)).isFalse();
        }
        // 知识库生命周期：manage_kbs（**不含** ingest）
        for (String[] mp : List.of(
                new String[]{"POST", "/api/open/v1/knowledge-bases"},
                new String[]{"DELETE", "/api/open/v1/knowledge-bases/{id}"})) {
            APIKeyRoutePolicy p = policy(a, mp[0], mp[1]);
            assertThat(p.hasCapability(APIKeyCapability.MANAGE_KBS)).isTrue();
            assertThat(p.hasCapability(APIKeyCapability.INGEST)).isFalse();
        }
    }

    @Test
    void wikiRoutesUseKnowledgebasePrefixWithoutHyphen() {
        APIKeyRouteAuthorizer a = catalog();
        // 读
        for (String[] mp : List.of(
                new String[]{"GET", "/api/v1/knowledgebase/{kb_id}/wiki/pages"},
                new String[]{"GET", "/api/v1/knowledgebase/{kb_id}/wiki/pages/{*slug}"},
                new String[]{"GET", "/api/v1/knowledgebase/{kb_id}/wiki/revisions/{*slug}"},
                new String[]{"GET", "/api/v1/knowledgebase/{kb_id}/wiki/index"},
                new String[]{"GET", "/api/v1/knowledgebase/{kb_id}/wiki/lint"})) {
            APIKeyRoutePolicy p = policy(a, mp[0], mp[1]);
            assertThat(p.hasCapability(APIKeyCapability.RETRIEVE)).isTrue();
            assertThat(p.hasCapability(APIKeyCapability.INGEST)).isFalse();
        }
        // 写
        for (String[] mp : List.of(
                new String[]{"POST", "/api/v1/knowledgebase/{kb_id}/wiki/pages"},
                new String[]{"PUT", "/api/v1/knowledgebase/{kb_id}/wiki/pages/{*slug}"},
                new String[]{"DELETE", "/api/v1/knowledgebase/{kb_id}/wiki/pages/{*slug}"},
                new String[]{"PUT", "/api/v1/knowledgebase/{kb_id}/wiki/move-page"},
                new String[]{"POST", "/api/v1/knowledgebase/{kb_id}/wiki/auto-fix"})) {
            APIKeyRoutePolicy p = policy(a, mp[0], mp[1]);
            assertThat(p.hasCapability(APIKeyCapability.INGEST)).isTrue();
            assertThat(p.hasCapability(APIKeyCapability.RETRIEVE)).isFalse();
        }
        // 连字符版本**没有**策略（default deny）——前缀写错会静默 403，这里钉住它
        assertThat(a.isDeclared("GET", "/api/admin/v1/knowledge-bases/{kb_id}/wiki/pages")).isFalse();
    }

    @Test
    void mcpRoutesDeclareManageMcpServices() {
        APIKeyRouteAuthorizer a = catalog();
        for (String[] mp : List.of(
                new String[]{"POST", "/api/v1/mcp-services"},
                new String[]{"GET", "/api/v1/mcp-services"},
                new String[]{"GET", "/api/v1/mcp-services/{id}"},
                new String[]{"PUT", "/api/v1/mcp-services/{id}"},
                new String[]{"DELETE", "/api/v1/mcp-services/{id}"},
                new String[]{"POST", "/api/v1/mcp-services/{id}/test"},
                new String[]{"GET", "/api/v1/mcp-services/{id}/tool-approvals"},
                new String[]{"PUT", "/api/v1/mcp-services/{id}/tool-approvals/{tool_name}"},
                new String[]{"PUT", "/api/v1/mcp-services/{id}/credentials"},
                new String[]{"DELETE", "/api/v1/mcp-services/{id}/credentials/{field}"},
                new String[]{"POST", "/api/v1/mcp-services/{id}/oauth/authorize-url"},
                new String[]{"GET", "/api/v1/mcp-services/{id}/oauth/status"},
                new String[]{"DELETE", "/api/v1/mcp-services/{id}/oauth/token"})) {
            APIKeyRoutePolicy p = policy(a, mp[0], mp[1]);
            assertThat(p.requireFullAccess()).isTrue();
            assertThat(p.hasCapability(APIKeyCapability.MANAGE_MCP_SERVICES)).isTrue();
        }
    }

    /**
     * Key 管理端点与 API 主体配置端点**必须保持未声明**，否则一把 Key 能给自己扩权。
     */
    @Test
    void tenantApiKeyManagementPathsStayDefaultDeny() {
        APIKeyRouteAuthorizer a = catalog();
        for (String[] mp : List.of(
                new String[]{"GET", "/api/admin/v1/tenants/{id}/open-api-keys"},
                new String[]{"POST", "/api/admin/v1/tenants/{id}/open-api-keys"},
                new String[]{"PUT", "/api/admin/v1/tenants/{id}/open-api-keys/{key_id}"},
                new String[]{"DELETE", "/api/admin/v1/tenants/{id}/open-api-keys/{key_id}"})) {
            assertThat(a.isDeclared(mp[0], mp[1]))
                    .as("%s %s must stay undeclared (default deny)", mp[0], mp[1])
                    .isFalse();
            assertThat(a.authorize(new TenantAPIKeyScope(0L, "tenant", true, null, null), mp[0], mp[1]))
                    .as("full-access key must not reach %s %s", mp[0], mp[1])
                    .isFalse();
        }
    }

    /** /agent/tool-approvals 未在策略表登记 → 对 API Key default-deny。 */
    @Test
    void agentToolApprovalRouteStaysDefaultDeny() {
        APIKeyRouteAuthorizer a = catalog();
        assertThat(a.isDeclared("POST", "/api/v1/agent/tool-approvals/{pending_id}")).isFalse();
        assertThat(a.isDeclared("POST", "/api/v1/agent/mcp-oauth-resolutions/{pending_id}")).isFalse();
    }

    @Test
    void authMeIsOpenToAnyValidKey() {
        APIKeyRouteAuthorizer a = catalog();
        // WP3a：auth/me 的 Key 自证入口迁 open 组（admin 组对 Key 一律 403）
        APIKeyRoutePolicy p = policy(a, "GET", "/api/open/v1/auth/me");
        assertThat(p.requireFullAccess()).isFalse();
        assertThat(p.platformOnly()).isFalse();
        assertThat(p.capabilities()).isEmpty();
        assertThat(a.authorize(TenantAPIKeyScope.empty(), "GET", "/api/open/v1/auth/me")).isTrue();
    }

    /**
     * 策略构造器形状钉子：把尚未接入路由、
     * 但后续模块必然要用的构造器先钉住形状（chat / read_agents 叠加 /
     * manage_spaces 不放宽分享 / message_history 不被 chat 满足）。
     */
    @Test
    void policyConstructorsMirrorGoRouterHelpers() {
        // 会话：chat 能力 + RequireFullAccess
        APIKeyRoutePolicy chat = APIKeyRoutePolicies.chatPolicy();
        assertThat(chat.requireFullAccess()).isTrue();
        assertThat(chat.capabilities()).containsExactly(APIKeyCapability.CHAT);

        // agent 读：chat / manage_agents / read_agents 三能力 any-of
        APIKeyRoutePolicy agentRead = APIKeyRoutePolicies.agentReadPolicy();
        assertThat(agentRead.capabilities()).containsExactlyInAnyOrder(
                APIKeyCapability.CHAT, APIKeyCapability.MANAGE_AGENTS, APIKeyCapability.READ_AGENTS);

        // 平台控制面：PlatformOnly + system_tenants_{read,manage}
        APIKeyRoutePolicy platform = APIKeyRoutePolicies.platformTenantsReadPolicy();
        assertThat(platform.platformOnly()).isTrue();
        assertThat(platform.hasCapability(APIKeyCapability.SYSTEM_TENANTS_READ)).isTrue();
        // 平台策略刻意**不**要求 full access（平台 Key 的 full_access 恒为 false）
        assertThat(platform.requireFullAccess()).isFalse();

        // 租户设置：manage_tenant_settings
        APIKeyRoutePolicy settings = APIKeyRoutePolicies.tenantSettingsPolicy();
        assertThat(settings.requireFullAccess()).isTrue();
        assertThat(settings.hasCapability(APIKeyCapability.MANAGE_TENANT_SETTINGS)).isTrue();

        // manage_spaces 永不满足"知识库管理"这类需要 manage_kbs 的路由
        APIKeyRoutePolicy spaces = APIKeyRoutePolicy.manageSpaces(APIKeyRoutePolicy.fullAccess());
        assertThat(spaces.capabilities()).containsExactly(APIKeyCapability.MANAGE_SPACES);
        assertThat(spaces.hasCapability(APIKeyCapability.MANAGE_KBS)).isFalse();

        // message_history 与 chat 是两条独立能力
        APIKeyRoutePolicy history = APIKeyRoutePolicy.messageHistory(APIKeyRoutePolicy.fullAccess());
        assertThat(history.hasCapability(APIKeyCapability.CHAT)).isFalse();
    }

    /** 每条策略构造器都只追加一条能力，且不污染入参（WithCapability 是纯函数）。 */
    @Test
    void everyConstructorAddsExactlyOneCapability() {
        APIKeyRoutePolicy base = APIKeyRoutePolicy.fullAccess();
        assertThat(APIKeyRoutePolicy.retrieve(base).capabilities()).containsExactly(APIKeyCapability.RETRIEVE);
        assertThat(APIKeyRoutePolicy.chat(base).capabilities()).containsExactly(APIKeyCapability.CHAT);
        assertThat(APIKeyRoutePolicy.readAgents(base).capabilities()).containsExactly(APIKeyCapability.READ_AGENTS);
        assertThat(APIKeyRoutePolicy.ingest(base).capabilities()).containsExactly(APIKeyCapability.INGEST);
        assertThat(APIKeyRoutePolicy.manageKnowledgeBases(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_KBS);
        assertThat(APIKeyRoutePolicy.manageAgents(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_AGENTS);
        assertThat(APIKeyRoutePolicy.messageHistory(base).capabilities())
                .containsExactly(APIKeyCapability.MESSAGE_HISTORY);
        assertThat(APIKeyRoutePolicy.manageModels(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_MODELS);
        assertThat(APIKeyRoutePolicy.manageMcpServices(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_MCP_SERVICES);
        assertThat(APIKeyRoutePolicy.manageDataSources(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_DATASOURCES);
        assertThat(APIKeyRoutePolicy.manageChannels(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_CHANNELS);
        assertThat(APIKeyRoutePolicy.manageVectorStores(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_VECTOR_STORES);
        assertThat(APIKeyRoutePolicy.manageStorageBackends(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_STORAGE_BACKENDS);
        assertThat(APIKeyRoutePolicy.manageWebSearch(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_WEB_SEARCH);
        assertThat(APIKeyRoutePolicy.manageMembers(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_MEMBERS);
        assertThat(APIKeyRoutePolicy.manageTenantSettings(base).capabilities())
                .containsExactly(APIKeyCapability.MANAGE_TENANT_SETTINGS);
        assertThat(base.capabilities()).isEmpty();
    }

    @Test
    void registeredRoutesReportDeclaredKeys() {
        APIKeyRouteAuthorizer a = catalog();
        assertThat(a.registeredRoutes()).containsKey("GET");
        assertThat(a.registeredRoutes().get("GET"))
                .contains("/api/open/v1/models", "/api/open/v1/auth/me", "/api/open/v1/tenants");
        assertThat(a.declaredNodes()).contains("POST /api/open/v1/knowledge-bases/{id}/documents");
    }
}
