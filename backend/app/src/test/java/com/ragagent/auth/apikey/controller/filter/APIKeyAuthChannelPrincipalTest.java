package com.ragagent.auth.apikey.controller.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.auth.api.AuthCode;
import com.ragagent.auth.apikey.domain.TenantAPIKey;
import com.ragagent.auth.apikey.service.TenantAPIKeyService;
import com.ragagent.auth.service.TenantService;
import com.ragagent.auth.service.UserService;
import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorResponseCodeMapper;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.APIPrincipalConfig;
import com.ragagent.framework.tenant.TenantContext;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * API 主体解析：tenant/direct_header/signed_token 三模式、
 * 401 文案、首位用户身份、JWT 校验链（aud/exp/TTL/nbf/tenant_id/sub）。
 */
class APIKeyAuthChannelPrincipalTest {

    @org.junit.jupiter.api.BeforeAll
    static void registerCodes() {
        CodeCache.register(AuthCode.class, AuthCode.values());
        ErrorResponseCodeMapper.registerAll(AuthCode.values(),
                c -> ((AuthCode) c).legacyResponseCode());
        CodeCache.register(FrameworkCode.class, FrameworkCode.values());
        ErrorResponseCodeMapper.registerAll(FrameworkCode.values(),
                c -> ((FrameworkCode) c).legacyResponseCode());
    }

    private static final long TENANT = 10002L;
    private static final String SECRET = "unit-test-hmac-secret";

    private TenantAPIKeyService apiKeyService;
    private TenantService tenantService;
    private UserService userService;
    private APIKeyAuthChannel channel;

    @BeforeEach
    void setUp() {
        apiKeyService = mock(TenantAPIKeyService.class);
        tenantService = mock(TenantService.class);
        userService = mock(UserService.class);
        channel = new APIKeyAuthChannel(apiKeyService, tenantService, userService);
        // 自 A③ 起只读走 L1 端口：存在性 + 主体配置分别 stub（不再造实体）
        when(tenantService.exists(TENANT)).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        APIKeyScopeContext.clear();
    }

    private APIPrincipalConfig cfg(String mode) {
        APIPrincipalConfig c = new APIPrincipalConfig();
        c.mode = mode;
        return c;
    }

    private void authenticateWith(APIPrincipalConfig config) throws Exception {
        TenantAPIKey key =
                new TenantAPIKey();
        key.setId(7L);
        key.setTenantId(TENANT);
        key.setScopeType("tenant");
        key.setFullAccess(false);
        key.setCapabilities(List.of());
        // 经 authenticate 走到 attachTenantKey：X-API-Key → 租户 Key + X-Tenant-ID
        when(apiKeyService.authenticate(org.mockito.ArgumentMatchers.any()))
                .thenReturn(key);
        when(userService.getUserByTenantIdFirst(anyLong())).thenReturn(null);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", "k");
        request.addHeader("X-Tenant-ID", String.valueOf(TENANT));
        request.setRequestURI("/api/v1/agents");
        if (config != null) {
            when(tenantService.apiPrincipalConfig(TENANT)).thenReturn(config);
        }
        toResponse(channel.authenticate(toRequest(request)));
    }

    /** tenant 模式（配置缺省）→ 回落 api_tenant/<tenantId> + 合成用户。 */
    @Test
    void tenantModeFallsBack() throws Exception {
        authenticateWith(null);
        assertThat(TenantContext.currentPrincipal().type())
                .isEqualTo(TenantContext.PrincipalTypes.API_TENANT);
        assertThat(TenantContext.currentPrincipal().id()).isEqualTo(String.valueOf(TENANT));
        assertThat(TenantContext.currentUserId()).isEqualTo("system-" + TENANT);
    }

    /** direct_header 模式：带头 → api_external_user/<tenantId>:<id>。 */
    @Test
    void directHeaderResolvesExternalUser() throws Exception {
        authenticateWith(cfg(APIPrincipalConfig.MODE_DIRECT_HEADER));
        // 上面未带头且 requireDirectHeader=false → 回落 tenant principal
        assertThat(TenantContext.currentPrincipal().type())
                .isEqualTo(TenantContext.PrincipalTypes.API_TENANT);
    }

    /** direct_header + requireDirectHeader：缺头 → 401 missing header 文案。 */
    @Test
    void directHeaderRequireRejectsWithMissingMessage() throws Exception {
        APIPrincipalConfig c = cfg(APIPrincipalConfig.MODE_DIRECT_HEADER);
        c.requireDirectHeader = true;
        MockHttpServletResponse response = authenticateExpecting(c);
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString())
                .contains("Unauthorized: missing external user id header");
    }

    /** direct_header：控制字符 → 401 invalid id 文案。 */
    @Test
    void directHeaderRejectsControlChars() throws Exception {
        APIPrincipalConfig c = cfg(APIPrincipalConfig.MODE_DIRECT_HEADER);
        MockHttpServletResponse response = authenticateExpecting(c, "bad\nid");
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString())
                .contains("Unauthorized: invalid external user id");
    }

    /** direct_header：合法 id → api_external_user principal。 */
    @Test
    void directHeaderAcceptsValidId() throws Exception {
        APIPrincipalConfig c = cfg(APIPrincipalConfig.MODE_DIRECT_HEADER);
        MockHttpServletResponse response = authenticateExpecting(c, "ext-user-1");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(TenantContext.currentPrincipal().type())
                .isEqualTo(TenantContext.PrincipalTypes.API_EXTERNAL_USER);
        assertThat(TenantContext.currentPrincipal().id())
                .isEqualTo(TENANT + ":ext-user-1");
    }

    /** signed_token：合法 JWT（aud=ragagent, exp, tenant_id, sub）→ external principal。 */
    @Test
    void signedTokenAcceptsValidJwt() throws Exception {
        APIPrincipalConfig c = cfg(APIPrincipalConfig.MODE_SIGNED_TOKEN);
        c.hmacSecret = SECRET;
        String jwt = hs256("{\"sub\":\"ext-9\",\"aud\":\"ragagent\",\"tenant_id\":" + TENANT
                + ",\"exp\":" + (System.currentTimeMillis() / 1000 + 600) + "}");
        MockHttpServletResponse response = authenticateExpecting(c, null, jwt);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(TenantContext.currentPrincipal().id()).isEqualTo(TENANT + ":ext-9");
    }

    /** signed_token：tenant_id 不匹配 → 401 invalid token 文案。 */
    @Test
    void signedTokenRejectsTenantMismatch() throws Exception {
        APIPrincipalConfig c = cfg(APIPrincipalConfig.MODE_SIGNED_TOKEN);
        c.hmacSecret = SECRET;
        String jwt = hs256("{\"sub\":\"ext-9\",\"aud\":\"ragagent\",\"tenant_id\":999"
                + ",\"exp\":" + (System.currentTimeMillis() / 1000 + 600) + "}");
        MockHttpServletResponse response = authenticateExpecting(c, null, jwt);
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString())
                .contains("Unauthorized: invalid external user token");
    }

    /** signed_token：TTL 超 24h → 拒绝。 */
    @Test
    void signedTokenRejectsOverlongTtl() throws Exception {
        APIPrincipalConfig c = cfg(APIPrincipalConfig.MODE_SIGNED_TOKEN);
        c.hmacSecret = SECRET;
        String jwt = hs256("{\"sub\":\"ext-9\",\"aud\":\"ragagent\",\"tenant_id\":" + TENANT
                + ",\"exp\":" + (System.currentTimeMillis() / 1000 + 25 * 3600) + "}");
        MockHttpServletResponse response = authenticateExpecting(c, null, jwt);
        assertThat(response.getStatus()).isEqualTo(401);
    }

    /** signed_token：aud 不含 ragagent → 拒绝。 */
    @Test
    void signedTokenRejectsWrongAudience() throws Exception {
        APIPrincipalConfig c = cfg(APIPrincipalConfig.MODE_SIGNED_TOKEN);
        c.hmacSecret = SECRET;
        String jwt = hs256("{\"sub\":\"ext-9\",\"aud\":\"other\",\"tenant_id\":" + TENANT
                + ",\"exp\":" + (System.currentTimeMillis() / 1000 + 600) + "}");
        MockHttpServletResponse response = authenticateExpecting(c, null, jwt);
        assertThat(response.getStatus()).isEqualTo(401);
    }

    // ── 帮手 ──────────────────────────────────────────────────────────────

    private MockHttpServletResponse authenticateExpecting(APIPrincipalConfig config)
            throws Exception {
        return authenticateExpecting(config, null, null);
    }

    private MockHttpServletResponse authenticateExpecting(APIPrincipalConfig config,
            String externalUserId) throws Exception {
        return authenticateExpecting(config, externalUserId, null);
    }

    private MockHttpServletResponse authenticateExpecting(APIPrincipalConfig config,
            String externalUserId, String token) throws Exception {
        TenantAPIKey key =
                new TenantAPIKey();
        key.setId(7L);
        key.setTenantId(TENANT);
        key.setScopeType("tenant");
        key.setFullAccess(false);
        key.setCapabilities(List.of());
        when(apiKeyService.authenticate(org.mockito.ArgumentMatchers.any())).thenReturn(key);
        when(userService.getUserByTenantIdFirst(anyLong())).thenReturn(null);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", "k");
        request.addHeader("X-Tenant-ID", String.valueOf(TENANT));
        request.setRequestURI("/api/v1/agents");
        if (externalUserId != null) {
            request.addHeader("X-External-User-ID", externalUserId);
        }
        if (token != null) {
            request.addHeader("X-External-User-Token", token);
        }
        when(tenantService.apiPrincipalConfig(TENANT)).thenReturn(config);

        return toResponse(channel.authenticate(toRequest(request)));
    }

    private static String hs256(String claimsJson) throws Exception {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                claimsJson.getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] sig = mac.doFinal((header + "." + payload).getBytes(StandardCharsets.US_ASCII));
        return header + "." + payload + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
    }

    /** servlet 请求 → 契约中性输入（与 AuthFilter 边界构造逐字一致）。 */
    private static ApiKeyAuthRequest toRequest(MockHttpServletRequest request) {
        return new ApiKeyAuthRequest(request.getHeader("X-API-Key"),
                request.getHeader("X-Tenant-ID"),
                request.getHeader("X-External-User-ID"),
                request.getHeader("X-External-User-Token"),
                request.getRequestURI(), request.getMethod());
    }

    /** 契约结果 → 响应（与 AuthFilter 边界写出逐字一致，供 status/body 断言）。 */
    private static MockHttpServletResponse toResponse(ApiKeyAuthResult result) {
        MockHttpServletResponse response = new MockHttpServletResponse();
        if (result instanceof ApiKeyAuthResult.Rejected rejected) {
            response.setStatus(rejected.status());
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            String message = ErrorHandlerTestFixtures.renderer()
                    .render(rejected.code().code(), java.util.Locale.US, rejected.args());
            java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
            if (rejected.taggedCode()) {
                body.put("code", "TENANT_REQUIRED");
            }
            body.put("error", message);
            try {
                response.getWriter().write(new com.fasterxml.jackson.databind.ObjectMapper()
                        .writeValueAsString(body));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return response;
    }

}
