package com.ragagent.mcp.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.mcp.api.McpCode;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * mcp 域业务码的七语种渲染与旧对外码对账。
 *
 * <p>重点钉住三层拼接链的字节兼容（控制器兜底 {0} ← 服务层 {0} ← 协议诊断）：
 * {@code Failed to get MCP service tools: failed to get MCP client: MCP service <name> is not enabled}
 * 是金片 {@code mcp-tools.json} 的逐字节契约。</p>
 */
class McpErrorI18nContractTest {

    @BeforeAll
    static void registerCodes() {
        register(McpCode.class, McpCode.values());
        register(FrameworkCode.class, FrameworkCode.values());
    }

    private static void register(Class<?> owner, DomainCode[] codes) {
        CodeCache.register(owner, codes);
    }

    private static String render(DomainCode code, String language, Object... args) {
        ErrorMessageRenderer renderer = ErrorHandlerTestFixtures.renderer();
        return renderer.render(code.code(), Locale.forLanguageTag(language), args);
    }

    @Test
    void serviceNotFoundRendersSevenLocalesAndKeepsLegacyCode() {
        assertEquals("MCP service not found", render(McpCode.SERVICE_NOT_FOUND, "en-US"));
        assertEquals("MCP 服务不存在", render(McpCode.SERVICE_NOT_FOUND, "zh-CN"));
        assertEquals("MCP 服務不存在", render(McpCode.SERVICE_NOT_FOUND, "zh-HK"));
        assertEquals("Servicio MCP no encontrado", render(McpCode.SERVICE_NOT_FOUND, "es-ES"));
        assertEquals("Serviço MCP não encontrado", render(McpCode.SERVICE_NOT_FOUND, "pt-BR"));
        assertEquals("Сервис MCP не найден", render(McpCode.SERVICE_NOT_FOUND, "ru-RU"));
        assertEquals("ไม่พบบริการ MCP", render(McpCode.SERVICE_NOT_FOUND, "th-TH"));
    }

    @Test
    void toolsFetchChainKeepsGoldenBytes() {
        // 金片 mcp-tools.json：三层拼接在 en-US 下逐字节一致
        String inner = render(McpCode.CLIENT_CREATE_FAILED, "en-US",
                "MCP service golden-mcp-renamed is not enabled");
        assertEquals("failed to get MCP client: MCP service golden-mcp-renamed is not enabled", inner);
        String outer = render(McpCode.TOOLS_FETCH_FAILED, "en-US", inner);
        assertEquals("Failed to get MCP service tools: failed to get MCP client: "
                + "MCP service golden-mcp-renamed is not enabled", outer);
    }


    @Test
    void ssrfGuidanceIsPreserved() {
        String en = render(McpCode.SSRF_BLOCKED, "en-US", "MCP service URL");
        assertTrue(en.contains("SSRF_WHITELIST_EXTRA"), en);
        String zh = render(McpCode.SSRF_BLOCKED, "zh-CN", "MCP service URL");
        assertTrue(zh.contains("SSRF_WHITELIST_EXTRA"), zh);
    }

    @Test
    void oauthRequiredDetailIsProtocolText() {
        // detail 是上游 RFC 9728 广告（协议字段），不参与翻译
        assertEquals("MCP server requires OAuth authorization; "
                + "open the service settings and authorize it first",
                render(McpCode.METADATA_OAUTH_REQUIRED, "en-US"));
        assertTrue(render(McpCode.METADATA_OAUTH_REQUIRED, "zh-CN").contains("OAuth"),
                "中文面仍需指明 OAuth 授权");
    }
}
