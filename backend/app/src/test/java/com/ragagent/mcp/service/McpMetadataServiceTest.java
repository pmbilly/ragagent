package com.ragagent.mcp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.TestObjectProviders;
import com.ragagent.TestSchema;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.mcp.domain.McpAuthConfig;
import com.ragagent.mcp.domain.McpAuthType;
import com.ragagent.mcp.domain.McpConfigFingerprint;
import com.ragagent.mcp.domain.McpMetadataSummary;
import com.ragagent.mcp.domain.McpPrincipal;
import com.ragagent.mcp.domain.McpService;
import com.ragagent.mcp.domain.McpTool;
import com.ragagent.mcp.dto.McpMetadata;
import com.ragagent.mcp.mapper.McpServiceMapper;
import com.ragagent.mcp.repository.McpMetadataRepository;
import com.ragagent.mcp.repository.McpServiceRepository;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * MCP 元数据刷新的服务层契约。
 *
 * <p>用 {@link com.sun.net.httpserver.HttpServer} 起一个最小的 JSON-RPC stub
 * （content-type: application/json，正是 Streamable HTTP 传输接受的形态之一）做端到端刷新。</p>
 */
@SpringBootTest
class McpMetadataServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOOL_DESCRIPTION = "Full description. ".repeat(100);
    private static final String TOOL_SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}},"
                    + "\"oneOf\":[{\"required\":[\"id\"]}],\"additionalProperties\":false}";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private McpServiceMapper mcpServiceMapper;
    @Autowired
    private McpMetadataRepository metadataRepo;
    @Autowired
    private SsrfGuard ssrfGuard;

    private McpServiceManagement svc;
    private McpMetadataService metadata;
    /** 进入本方法时的进程级白名单（SsrfGuard 是 static，改后必须还原）。 */
    private SsrfGuard.Whitelist whitelistSnapshot;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
        whitelistSnapshot = SsrfGuard.snapshotWhitelist();
        ssrfGuard.reloadWhitelist("127.0.0.1,example.com");
        svc = new McpServiceManagement(new McpServiceRepository(mcpServiceMapper), null, ssrfGuard,
                TestObjectProviders.empty(), TestObjectProviders.empty());
        metadata = new McpMetadataService(new McpServiceRepository(mcpServiceMapper), metadataRepo,
                TestObjectProviders.empty());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SsrfGuard.restoreWhitelist(whitelistSnapshot);
    }

    private void seedService(String id, String url, McpAuthType authType) {
        McpService s = new McpService();
        s.setId(Long.valueOf(id));
        s.setTenantId(1L);
        s.setName("Orders");
        s.setDescription("My overview");
        s.setUsageInstructions("My guidance");
        s.setEnabled(true);
        s.setTransportType("http-streamable");
        s.setUrl(url);
        if (authType != null) {
            McpAuthConfig auth = new McpAuthConfig();
            auth.setAuthType(authType);
            s.setAuthConfig(auth);
        }
        OffsetDateTime ts = OffsetDateTime.now(ZoneOffset.UTC);
        s.setCreatedAt(ts);
        s.setUpdatedAt(ts);
        mcpServiceMapper.insert(s);
    }

    private static McpTool tool(String name, String description) {
        try {
            return new McpTool(name, description, JSON.readTree(TOOL_SCHEMA));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ── 可离线验证的部分（persist / get / stale / 作用域 / 限额） ─────────

    @Test
    void neverSynchronizedReturnsNullAndDocumentationEditsDoNotInvalidate() {
        seedService("1", "https://example.com/mcp", null);

        assertNull(metadata.getMCPMetadata(1, "1"), "只读已落库快照；从未同步过 = null");

        metadata.persistMCPMetadata(1, "1",
                List.of(tool("live", "from chat")), "from-chat");

        McpMetadata got = metadata.getMCPMetadata(1, "1");
        assertNotNull(got);
        assertEquals("live", got.getTools().get(0).getName());
        assertEquals("from-chat", got.getInstructions());
        assertFalse(got.isStale());

        // 改文档不改上游身份
        svc.updateMCPService(serviceFixture("1", "Edited overview", "Edited guidance"),
                McpServiceManagement.updateFields("description", "usageInstructions"));
        got = metadata.getMCPMetadata(1, "1");
        assertFalse(got.isStale(), "文档编辑不能让快照变陈旧");
        assertEquals("Edited guidance", svc.getMCPServiceById(1, "1").getUsageInstructions());

        // 改连接配置必须让快照变陈旧
        svc.updateMCPService(serviceFixtureWithUrl("1", "https://example.com/changed"), null);
        got = metadata.getMCPMetadata(1, "1");
        assertTrue(got.isStale(), "URL 变了 → 上游身份变了 → 快照陈旧");
    }

    private static McpService serviceFixture(String id, String description, String usageInstructions) {
        McpService u = new McpService();
        u.setId(Long.valueOf(id));
        u.setTenantId(1L);
        u.setDescription(description);
        u.setUsageInstructions(usageInstructions);
        return u;
    }

    private static McpService serviceFixtureWithUrl(String id, String url) {
        McpService u = new McpService();
        u.setId(Long.valueOf(id));
        u.setTenantId(1L);
        u.setUrl(url);
        return u;
    }

    @Test
    void anotherTenantMustNotAccessTheSnapshot() {
        seedService("1", null, null);
        metadata.persistMCPMetadata(1, "1", List.of(tool("t", "")), "i");

        McpMetadataException e = assertThrows(McpMetadataException.class,
                () -> metadata.getMCPMetadata(2, "1"));
        assertEquals(McpMetadataException.Kind.SERVICE_NOT_FOUND, e.kind());
    }

    @Test
    void commitRejectsInvalidToolNames() {
        seedService("1", null, null);
        McpService service = mcpServiceMapper.getByIdForTenant(1L, 1L);

        McpMetadataException dup = assertThrows(McpMetadataException.class,
                () -> metadata.commitMCPMetadata(1, service, "", List.of(tool("a", ""), tool("a", "")),
                        "", "", "", "", OffsetDateTime.now(ZoneOffset.UTC)));
        assertEquals(McpMetadataException.Kind.INVALID_TOOLS, dup.kind());

        McpMetadataException empty = assertThrows(McpMetadataException.class,
                () -> metadata.commitMCPMetadata(1, service, "", List.of(tool("", "")),
                        "", "", "", "", OffsetDateTime.now(ZoneOffset.UTC)));
        assertEquals(McpMetadataException.Kind.INVALID_TOOLS, empty.kind());
    }

    @Test
    void commitRejectsDirectoriesOverEightMiB() {
        seedService("1", null, null);
        McpService service = mcpServiceMapper.getByIdForTenant(1L, 1L);
        String huge = "x".repeat(9 * 1024 * 1024);

        McpMetadataException e = assertThrows(McpMetadataException.class,
                () -> metadata.commitMCPMetadata(1, service, "", List.of(tool("big", huge)),
                        "", "", "", "", OffsetDateTime.now(ZoneOffset.UTC)));
        assertEquals(McpMetadataException.Kind.TOO_LARGE, e.kind());
    }

    @Test
    void commitRejectsWhenConnectionChangedDuringRefresh() {
        seedService("1", "https://example.com/mcp", null);
        McpService staleView = mcpServiceMapper.getByIdForTenant(1L, 1L);

        // 模拟"刷新途中连接配置被改"：库里换了 URL，内存里还是旧视图
        jdbc.update("UPDATE mcp_services SET url = ? WHERE id = ?",
                "https://example.com/other", "1");

        McpMetadataException e = assertThrows(McpMetadataException.class,
                () -> metadata.commitMCPMetadata(1, staleView, "", List.of(tool("t", "")),
                        "", "", "", "", OffsetDateTime.now(ZoneOffset.UTC)));
        assertEquals(McpMetadataException.Kind.CONNECTION_CHANGED, e.kind());
        assertNull(metadataRepo.getMetadata(1, 1L, ""), "被拒的提交不得留下部分目录");
    }

    @Test
    void oauthSnapshotsAreScopedToTheAuthorisingPrincipal() {
        seedService("1", "https://example.com/mcp", null);
        McpMetadata saved = persist("1", List.of(tool("shared", "")));

        // 切换成 OAuth 服务后：没有 principal 就根本读不了
        McpService stored = mcpServiceMapper.getByIdForTenant(1L, 1L);
        McpAuthConfig auth = new McpAuthConfig();
        auth.setAuthType(McpAuthType.OAUTH);
        stored.setAuthConfig(auth);
        mcpServiceMapper.updatePartial(stored);

        McpMetadataException e = assertThrows(McpMetadataException.class,
                () -> metadata.getMCPMetadata(1, "1"));
        assertEquals(McpMetadataException.Kind.PRINCIPAL_REQUIRED, e.kind());

        TenantContext.Principal userA = new TenantContext.Principal(McpPrincipal.WEB_USER, "a");
        TenantContext.Principal userB = new TenantContext.Principal(McpPrincipal.WEB_USER, "b");

        // A 存自己的快照，B 看不到
        TenantContext.set(1L, userA, null, false, "a", false);
        McpMetadata personal = new McpMetadata();
        personal.setTenantId(1L);
        personal.setServiceId(1L);
        personal.setPrincipal(McpPrincipal.storageId(userA));
        personal.setConfigFingerprint(McpConfigFingerprint.of(stored));
        personal.setSyncedAt(OffsetDateTime.now(ZoneOffset.UTC));
        personal.setInstructions(saved.getInstructions());
        personal.setTools(List.of(tool("personal", "")));
        metadataRepo.saveMetadata(personal);

        McpMetadata gotA = metadata.getMCPMetadata(1, "1");
        assertNotNull(gotA);
        assertFalse(gotA.isStale());
        assertEquals("personal", gotA.getTools().get(0).getName());

        TenantContext.set(1L, userB, null, false, "b", false);
        assertNull(metadata.getMCPMetadata(1, "1"),
                "绝不能回落到别人的或曾经共享的快照");
    }

    @Test
    void listSummariesPicksTheRightPrincipalPerService() {
        seedService("4", null, null);
        seedService("3", null, null);
        persist("4", List.of(tool("a", ""), tool("b", "")));

        // oauth 服务 + A 的私有快照
        McpService oauthService = mcpServiceMapper.getByIdForTenant(1L, 3L);
        McpAuthConfig auth = new McpAuthConfig();
        auth.setAuthType(McpAuthType.OAUTH);
        oauthService.setAuthConfig(auth);
        mcpServiceMapper.updatePartial(oauthService);
        TenantContext.Principal userA = new TenantContext.Principal(McpPrincipal.WEB_USER, "a");
        TenantContext.set(1L, userA, null, false, "a", false);
        McpMetadata personal = new McpMetadata();
        personal.setTenantId(1L);
        personal.setServiceId(3L);
        personal.setPrincipal(McpPrincipal.storageId(userA));
        personal.setConfigFingerprint(McpConfigFingerprint.of(oauthService));
        personal.setSyncedAt(OffsetDateTime.now(ZoneOffset.UTC));
        personal.setTools(List.of(tool("only-a", "")));
        metadataRepo.saveMetadata(personal);

        List<McpService> services = mcpServiceMapper.listForTenant(1L);
        Map<Long, McpMetadataSummary> summaries =
                metadata.listMCPMetadataSummaries(1L, services);

        assertEquals(2, summaries.get(4L).getToolCount());
        assertEquals(1, summaries.get(3L).getToolCount(),
                "OAuth 服务只认当前 principal 的那一份");
        assertFalse(summaries.get(3L).getPrincipal().isEmpty());

        // 没有 principal 时 OAuth 服务被跳过，非 OAuth 服务照常
        TenantContext.clear();
        Map<Long, McpMetadataSummary> anonymous =
                metadata.listMCPMetadataSummaries(1L, services);
        assertNotNull(anonymous.get(4L));
        assertNull(anonymous.get(3L));
    }

    private McpMetadata persist(String id, List<McpTool> tools) {
        metadata.persistMCPMetadata(1, id, tools, "from-chat");
        return metadata.getMCPMetadata(1, id);
    }

    // ── 端到端刷新（本地 stub MCP 服务端） ───────────────────────────────

    @Test
    void refreshConnectsUpstreamAndKeepsLastSnapshotOnFailure() throws Exception {
        HttpServer upstream = startStubServer();
        try {
            seedService("1", "http://127.0.0.1:" + upstream.getAddress().getPort() + "/mcp", null);

            McpMetadata saved = metadata.refreshMCPMetadata(1, "1");
            assertEquals("Original server instructions", saved.getInstructions());
            assertEquals("Orders", saved.getServerName());
            assertEquals("2", saved.getServerVersion());
            assertEquals("Full description", saved.getServerDescription());
            assertEquals(1, saved.getTools().size());
            assertEquals(TOOL_DESCRIPTION, saved.getTools().get(0).getDescription());
            assertEquals(TOOL_SCHEMA,
                    JSON.writeValueAsString(saved.getTools().get(0).getInputSchema()));
        } finally {
            upstream.stop(0);
        }

        // 上游已关闭：刷新必须失败，且保留上一次快照
        assertThrows(BizException.class,
                () -> metadata.refreshMCPMetadata(1, "1"));
        McpMetadata got = metadata.getMCPMetadata(1, "1");
        assertNotNull(got);
        assertEquals(1, got.getTools().size(), "失败的刷新必须保留已落库的快照");
        assertFalse(got.isStale());
    }

    /** 最小可用的 MCP 服务端：application/json 响应 + initialize 的 session 头。 */
    private HttpServer startStubServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            try {
                byte[] raw = exchange.getRequestBody().readAllBytes();
                JsonNode request = JSON.readTree(raw);
                String method = request.path("method").asText("");
                JsonNode id = request.get("id");
                switch (method) {
                    case "initialize" -> {
                        ObjectNode result = JSON.createObjectNode();
                        result.put("protocolVersion", "2024-11-05");
                        result.set("capabilities", JSON.createObjectNode());
                        ObjectNode info = result.putObject("serverInfo");
                        info.put("name", "Orders");
                        info.put("version", "2");
                        info.put("description", "Full description");
                        result.put("instructions", "Original server instructions");
                        exchange.getResponseHeaders().set("Mcp-Session-Id", UUID.randomUUID().toString());
                        respond(exchange, id, result);
                    }
                    case "tools/list" -> {
                        ObjectNode result = JSON.createObjectNode();
                        ObjectNode tool = JSON.createObjectNode();
                        tool.put("name", "get_order");
                        tool.put("description", TOOL_DESCRIPTION);
                        tool.set("inputSchema", JSON.readTree(TOOL_SCHEMA));
                        result.putArray("tools").add(tool);
                        respond(exchange, id, result);
                    }
                    default -> {
                        // notifications/initialized 等通知：202 = 已受理，无响应体
                        exchange.sendResponseHeaders(202, -1);
                        exchange.close();
                    }
                }
            } catch (Exception e) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, JsonNode id,
                                ObjectNode result) throws IOException {
        ObjectNode envelope = JSON.createObjectNode();
        envelope.put("jsonrpc", "2.0");
        if (id != null) {
            envelope.set("id", id);
        }
        envelope.set("result", result);
        byte[] body = JSON.writeValueAsBytes(envelope);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /** 供调试：打印 utf-8 字节数 */
    static int utf8Length(String s) {
        return s == null ? 0 : s.getBytes(StandardCharsets.UTF_8).length;
    }
}
