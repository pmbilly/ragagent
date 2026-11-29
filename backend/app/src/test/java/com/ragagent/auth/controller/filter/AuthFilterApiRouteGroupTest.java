package com.ragagent.auth.controller.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.ragagent.auth.apikey.controller.filter.APIKeyAuthChannel;
import com.ragagent.auth.service.UserService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * REST 三组（WP2C）认证边界负向测试：匿名白名单 method+path 精确性、
 * 路径穿越拒绝、Embed 绕过只对访客面生效、沙箱终端识别最终 admin 目标。
 */
class AuthFilterApiRouteGroupTest {

    @org.junit.jupiter.api.BeforeAll
    static void installRenderer() {
        com.ragagent.framework.error.CodeCache.register(
                com.ragagent.auth.api.AuthCode.class,
                com.ragagent.auth.api.AuthCode.values());
        com.ragagent.framework.error.CodeCache.register(
                com.ragagent.framework.error.FrameworkCode.class,
                com.ragagent.framework.error.FrameworkCode.values());
        com.ragagent.framework.web.error.StaticErrorRenderer.install(
                com.ragagent.fixtures.ErrorHandlerTestFixtures.renderer(),
                new com.ragagent.framework.web.error.ErrorLocaleResolver());
    }

    private AuthFilter filter() {
        return new AuthFilter(mock(UserService.class), mock(WsAuthService.class),
                mock(APIKeyAuthChannel.class));
    }

    @Test
    void anonymousWhitelistRequiresExactMethodAndPath() {
        assertThat(AuthFilter.isNoAuthAPI("/api/admin/v1/auth/login", "POST"))
                .as("admin 组目标路径匿名可用").isTrue();
        assertThat(AuthFilter.isNoAuthAPI("/api/admin/v1/auth/login", "POST"))
                .as("旧管理路径不再匿名可用（矩阵 action=migrate 已切目标）").isFalse();
        assertThat(AuthFilter.isNoAuthAPI("/api/admin/v1/auth/login", "GET"))
                .as("同路径换 method 不能绕过").isFalse();
        assertThat(AuthFilter.isNoAuthAPI("/api/admin/v1/auth/login/extra", "POST"))
                .as("相似前缀不能绕过（精确匹配而非 startsWith）").isFalse();
    }

    @Test
    void embedBypassOnlyAppliesToVisitorGroup() throws Exception {
        AuthFilter filter = filter();
        FilterChain noop = (req, res) -> { };

        MockHttpServletResponse visitorResp = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/embed/1/config"),
                visitorResp, noop);

        MockHttpServletResponse adminResp = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/api/admin/v1/embed/1/config"),
                adminResp, noop);
        assertThat(adminResp.getStatus())
                .as("admin 组的同形 embed 后缀不得借访客绕过（无凭据 401）")
                .isEqualTo(401);
    }

    @Test
    void pathTraversalSegmentsAreRejected() throws Exception {
        AuthFilter filter = filter();
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/v1/embed/../api/v1/sessions");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
            throw new AssertionError("点段路径不得进入下游");
        });
        assertThat(response.getStatus()).isEqualTo(400);
    }

    @Test
    void sandboxTerminalRecognizesFinalAdminTarget() {
        assertThat(AuthFilter.isSandboxTerminalPath("/api/v1/sessions/abc/sandbox/terminal")).isTrue();
        assertThat(AuthFilter.isSandboxTerminalPath("/api/admin/v1/sessions/abc/sandbox/terminal"))
                .as("沙箱终端识别支持最终 admin 目标（迁移期两个前缀并存）").isTrue();
        assertThat(AuthFilter.isSandboxTerminalPath("/api/admin/v1/sessions/a/b/sandbox/terminal"))
                .as("多段 id 不是沙箱终端路径").isFalse();
        assertThat(AuthFilter.isSandboxTerminalPath("/api/open/v1/sessions/abc/sandbox/terminal"))
                .as("open 组不承载沙箱终端").isFalse();
    }
}
