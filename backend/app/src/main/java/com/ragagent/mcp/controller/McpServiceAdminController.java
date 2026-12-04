package com.ragagent.mcp.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.jsonbind.ToolJson;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.DynamicJsonBody;
import com.ragagent.mcp.api.McpCode;
import com.ragagent.mcp.domain.McpAdvancedConfig;
import com.ragagent.mcp.domain.McpAuthConfig;
import com.ragagent.mcp.domain.McpAuthType;
import com.ragagent.mcp.domain.McpMetadataSummary;
import com.ragagent.mcp.domain.McpResource;
import com.ragagent.mcp.domain.McpService;
import com.ragagent.mcp.domain.McpStdioConfig;
import com.ragagent.mcp.domain.McpTestResult;
import com.ragagent.mcp.domain.McpTool;
import com.ragagent.mcp.dto.McpServiceCreateRequest;
import com.ragagent.mcp.dto.McpServiceResponse;
import com.ragagent.mcp.protocol.McpServiceUrls;
import com.ragagent.mcp.service.McpServiceManagement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP 服务 CRUD 协作者（自 {@link McpServiceController} 拆出）：创建/列表/详情/更新/删除、
 * 连接测试、工具与资源读取。更新端点为存在性映射的 210 行单函数。
 * 持门面回引（ctrl）取 mcpServiceService/ssrfGuard；响应助手经门面类名调用。
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/mcp-services", "/api/open/v1/mcp-services"})
@Tag(name = "MCP")
public class McpServiceAdminController {

    private static final Logger log = LoggerFactory.getLogger(McpServiceAdminController.class);

    private final McpServiceManagement mcpServiceService;
    private final SsrfGuard ssrfGuard;
    private final ErrorMessageRenderer errorRenderer;

    public McpServiceAdminController(McpServiceManagement mcpServiceService, SsrfGuard ssrfGuard,
                                     ErrorMessageRenderer errorRenderer) {
        this.mcpServiceService = mcpServiceService;
        this.ssrfGuard = ssrfGuard;
        this.errorRenderer = errorRenderer;
    }

    // ── 创建 ─────────────────────────────────────────────────────────────

    /** 权限 Admin+。 */
    @PostMapping
    public ResponseEntity<McpServiceResponse> createMCPService(
            @RequestBody(required = false) McpServiceCreateRequest req) {
        if (req == null) {
            // 空 body → "No content to map due to end-of-input"
            throw BizException.of(FrameworkCode.JSON_EMPTY_BODY, 400);
        }
        long tenantId = McpControllerPresentation.requireTenant();
        McpService service = req.toService();
        service.setTenantId(tenantId);
        // 落库语义：非指针 bool 的零值会被列默认值 true 替换并回写内存结构，
        // 因此 POST /mcp-services 无论传不传 enabled（哪怕显式传 false）落库与响应都是 true
        // ——创建路径根本无法产出 disabled 的服务。Java 的 primitive boolean 零值是 false，
        // 不补这一步行为就会漂移；这里显式对齐该效果。
        service.setEnabled(true);

        // 出站 URL 的 SSRF 校验
        validateServiceUrlForSsrf(service.getUrl());
        try {
            McpServiceUrls.validateServiceOutboundUrls(service);
        } catch (RuntimeException e) {
            log.warn("SSRF validation failed for MCP service configuration", e);
            throw BizException.of(McpCode.OUTBOUND_URL_INVALID, 400);
        }

        try {
            mcpServiceService.createMCPService(service);
        } catch (BizException e) {
            log.error("Failed to create MCP service, service_name={}",
                    LogSanitizer.sanitize(service.getName()), e);
            throw BizException.of(McpCode.CREATE_FAILED, 500, McpControllerPresentation.rawMessage(e, errorRenderer));
        }

        // 响应用 McpServiceResponse：密钥字段在构造期就不存在，无需运行时脱敏。
        // 创建类端点 → 201 + 资源视图
        return ResponseEntity.status(201).body(
                McpServiceResponse.from(service, McpControllerPresentation.canViewIntegrationSecrets()));
    }

    // ── 列表 / 详情 ──────────────────────────────────────────────────────

    /** 权限 Viewer+。 */
    @GetMapping
    public ResponseEntity<List<McpServiceResponse>> listMCPServices() {
        long tenantId = McpControllerPresentation.requireTenant();
        List<McpService> services;
        try {
            services = mcpServiceService.listMCPServices(tenantId);
        } catch (BizException e) {
            log.error("Failed to list MCP services, tenant_id={}", tenantId, e);
            throw BizException.of(McpCode.LIST_FAILED, 500, McpControllerPresentation.rawMessage(e, errorRenderer));
        }
        return McpControllerPresentation.ok(mcpServiceResponses(tenantId, services));
    }

    /** 权限 Viewer+。 */
    @GetMapping("/{id}")
    public ResponseEntity<McpServiceResponse> getMCPService(@PathVariable("id") String id) {
        long tenantId = McpControllerPresentation.requireTenant();
        McpService service;
        try {
            service = mcpServiceService.getMCPServiceById(tenantId, McpControllerPresentation.sanitize(id));
        } catch (RuntimeException e) {
            log.debug("MCP service not found, service_id={}", McpControllerPresentation.sanitize(id));
            throw BizException.of(McpCode.SERVICE_NOT_FOUND, 404);
        }
        return McpControllerPresentation.ok(mcpServiceResponses(tenantId, List.of(service)).get(0));
    }

    // ── 更新（handler 210 行单函数：存在性语义 + 凭据保护 + 连接失效 + DTO 组装） ──

    /**
     * 权限 Admin+。
     *
     * <p>标量字段用<b>存在性映射</b>（updateFields），因为零值无法区分
     * "没传"与"显式清空"；非标量字段按类型判断，类型不符即静默跳过。
     * 秘密字段（auth_config.api_key / token）<b>永不</b>从主 PUT 读取，只记一条 deprecation 日志。</p>
     */
    @PutMapping("/{id}")
    public ResponseEntity<McpServiceResponse> updateMCPService(@PathVariable("id") String id,
                                              @RequestBody(required = false) DynamicJsonBody payload) {
        if (payload == null || payload.value() == null) {
            throw BizException.of(FrameworkCode.JSON_EMPTY_BODY, 400);
        }
        JsonNode updateData = payload.value();
        if (!updateData.isObject() && !updateData.isNull()) {
            throw BizException.of(McpCode.REQUEST_BODY_NOT_OBJECT, 400,
                    ToolJson.expectedObjectMessage(updateData));
        }
        long tenantId = McpControllerPresentation.requireTenant();
        String serviceId = McpControllerPresentation.sanitize(id);

        McpService service = new McpService();
        service.setId(IdCodec.required(serviceId, "id"));
        service.setTenantId(tenantId);

        // 记录哪些字段被显式更新
        Map<String, Boolean> updateFields = new LinkedHashMap<>();

        if (updateData.has("usageInstructions")) {
            JsonNode raw = updateData.get("usageInstructions");
            String instructions = raw.isTextual() ? raw.asText().trim() : "";
            if (!raw.isTextual() || instructions.isEmpty()
                    || instructions.codePointCount(0, instructions.length()) > 16000) {
    throw BizException.of(McpCode.USAGE_INSTRUCTIONS_LIMIT, 400);
            }
            service.setUsageInstructions(instructions);
            updateFields.put("usageInstructions", true);
        }

        if (updateData.path("name").isTextual()) {
            service.setName(updateData.get("name").asText());
            updateFields.put("name", true);
        }
        if (updateData.path("description").isTextual()) {
            service.setDescription(updateData.get("description").asText());
            updateFields.put("description", true);
        }
        if (updateData.path("enabled").isBoolean()) {
            // 显式 true/false 都算更新
            service.setEnabled(updateData.get("enabled").asBoolean());
            updateFields.put("enabled", true);
        }
        if (updateData.path("transportType").isTextual()) {
            service.setTransportType(updateData.get("transportType").asText());
        }
        if (updateData.path("url").isTextual() && !updateData.get("url").asText().isEmpty()) {
            service.setUrl(updateData.get("url").asText());
        } else if (updateData.has("url")) {
            // 显式 null / 空串：置 null。⚠️ 应用层"URL 非空才更新"的判断会让
            // 这一步在落库时变成空操作——既有分层语义如此，不在这里"修好"。
            service.setUrl(null);
        }

        // 更新后的 URL 仍需 SSRF 校验
        validateServiceUrlForSsrf(service.getUrl());

        if (updateData.path("stdioConfig").isObject()) {
            JsonNode stdioConfig = updateData.get("stdioConfig");
            McpStdioConfig config = new McpStdioConfig();
            if (stdioConfig.path("command").isTextual()) {
                config.setCommand(stdioConfig.get("command").asText());
            }
            if (stdioConfig.path("args").isArray()) {
                // 非字符串元素占位为空串（不是丢弃）
                JsonNode args = stdioConfig.get("args");
                List<String> list = new ArrayList<>(args.size());
                for (JsonNode arg : args) {
                    list.add(arg.isTextual() ? arg.asText() : "");
                }
                config.setArgs(list);
            }
            service.setStdioConfig(config);
        }
        if (updateData.path("envVars").isObject()) {
            service.setEnvVars(stringMap(updateData.get("envVars")));
        }
        if (updateData.path("headers").isObject()) {
            service.setHeaders(stringMap(updateData.get("headers")));
        }
        if (updateData.path("authConfig").isObject()) {
            JsonNode authConfig = updateData.get("authConfig");
            McpAuthConfig auth = new McpAuthConfig();
            // 秘密字段刻意不从主 PUT 读取：它们走 /credentials 子资源，
            // 这样改超时/启用之类的无关配置不可能误伤已存的凭据。
            // 客户端仍在发就记一条告警，便于发现陈旧的调用方。
            if (authConfig.has("api_key")) {
                log.debug("deprecated: api_key in PUT /mcp-services/{} body is ignored; "
                        + "use PUT /credentials instead", serviceId);
            }
            if (authConfig.has("token")) {
                log.debug("deprecated: token in PUT /mcp-services/{} body is ignored; "
                        + "use PUT /credentials instead", serviceId);
            }
            // CustomHeaders 是结构性配置（不是秘密）：null 保持既有，非 null 整体替换
            if (authConfig.path("customHeaders").isObject()) {
                auth.setCustomHeaders(stringMap(authConfig.get("customHeaders")));
            }
            // auth_type / scopes / auth_server_metadata_url 属非秘密 OAuth 配置，允许经主 PUT 切换。
            // 写侧用 parseStrict：未知取值 → 400（不再静默写 null。历史缺陷：
            // 前端发 "apiKey"、枚举取值 "api_key"，策略被静默清空、凭据改发 X-API-Key）。
            if (authConfig.path("authType").isTextual()) {
                try {
                    auth.setAuthType(McpAuthType.parseStrict(authConfig.get("authType").asText()));
                } catch (IllegalArgumentException e) {
                    log.warn("Rejected unknown authType in MCP service update, service_id={}", serviceId);
                    throw BizException.of(McpCode.AUTH_TYPE_INVALID, 400);
                }
                updateFields.put("authType", true);
            }
            // api_key_header 是非秘密的结构配置（承载 api_key 的头名），与 custom_headers 同路
            if (authConfig.path("apiKeyHeader").isTextual()) {
                auth.setApiKeyHeader(authConfig.get("apiKeyHeader").asText());
                updateFields.put("apiKeyHeader", true);
            }
            if (authConfig.path("scopes").isArray()) {
                List<String> scopes = new ArrayList<>();
                for (JsonNode s : authConfig.get("scopes")) {
                    if (s.isTextual()) {
                        scopes.add(s.asText());
                    }
                }
                auth.setScopes(scopes);
            }
            if (authConfig.path("authServerMetadataUrl").isTextual()) {
                auth.setAuthServerMetadataUrl(authConfig.get("authServerMetadataUrl").asText());
            }
            service.setAuthConfig(auth);
        }
        if (updateData.path("advancedConfig").isObject()) {
            JsonNode advanced = updateData.get("advancedConfig");
            McpAdvancedConfig config = new McpAdvancedConfig();
            // 仅接受 JSON number → int；其它类型静默跳过
            if (advanced.path("timeout").isNumber()) {
                config.setTimeout(advanced.get("timeout").asInt());
            }
            if (advanced.path("retryCount").isNumber()) {
                config.setRetryCount(advanced.get("retryCount").asInt());
            }
            if (advanced.path("retryDelay").isNumber()) {
                config.setRetryDelay(advanced.get("retryDelay").asInt());
            }
            service.setAdvancedConfig(config);
        }

        try {
            McpServiceUrls.validateServiceOutboundUrls(service);
        } catch (RuntimeException e) {
            log.warn("SSRF validation failed for MCP service update", e);
            throw BizException.of(McpCode.OUTBOUND_URL_INVALID, 400);
        }

        try {
            mcpServiceService.updateMCPService(service, updateFields);
        } catch (BizException e) {
            log.error("Failed to update MCP service, service_id={}", serviceId, e);
            throw BizException.of(McpCode.UPDATE_FAILED, 500, McpControllerPresentation.rawMessage(e, errorRenderer));
        }

        log.info("MCP service updated successfully: {}", serviceId);

        // 重新读回：拾取服务端的合并结果（CustomHeaders 保留等），并用"无秘密"的 DTO 响应
        McpService stored;
        try {
            stored = mcpServiceService.getMCPServiceById(tenantId, serviceId);
        } catch (RuntimeException e) {
            throw BizException.of(McpCode.FETCH_UPDATED_FAILED, 500, McpControllerPresentation.rawMessage(e, errorRenderer));
        }
        return McpControllerPresentation.ok(mcpServiceResponses(tenantId, List.of(stored)).get(0));
    }

    // ── 删除 ─────────────────────────────────────────────────────────────

    /** 权限 Admin+。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteMCPService(@PathVariable("id") String id) {
        long tenantId = McpControllerPresentation.requireTenant();
        String serviceId = McpControllerPresentation.sanitize(id);
        try {
            mcpServiceService.deleteMCPService(tenantId, serviceId);
        } catch (BizException e) {
            log.error("Failed to delete MCP service, service_id={}", serviceId, e);
            throw BizException.of(McpCode.DELETE_FAILED, 500, McpControllerPresentation.rawMessage(e, errorRenderer));
        }
        log.info("MCP service deleted successfully: {}", serviceId);
        // 同步完成的删除，无业务数据
        return ApiResponse.ok();   // 204 退役 ⇒ 200 + 外壳
    }

    // ── 连接测试 / 工具 / 资源 ────────────────────────────────────────────

    /**
     * 权限 Admin+（会主动探测外部基础设施）。
     *
     * <p>与其它端点不同：连接失败也返回 <b>200</b>，把失败装进
     * {@code data.success=false} 的业务结果里，前端据此渲染测试面板。</p>
     */
    @PostMapping("/{id}/test")
    public ResponseEntity<McpTestResult> testMCPService(@PathVariable("id") String id) {
        long tenantId = McpControllerPresentation.requireTenant();
        String serviceId = McpControllerPresentation.sanitize(id);
        log.info("Testing MCP service: {}", serviceId);

        McpTestResult result;
        try {
            result = mcpServiceService.testMCPService(tenantId, serviceId);
        } catch (RuntimeException e) {
            log.error("MCP service test failed, service_id={}", serviceId, e);
            return McpControllerPresentation.ok(McpTestResult.fail("Test failed: " + McpControllerPresentation.rawMessage(e, errorRenderer)));
        }
        log.info("MCP service test completed: {}, success: {}", serviceId, result.isSuccess());
        return McpControllerPresentation.ok(result);
    }

    /** 权限 Viewer+（不落库）。 */
    @GetMapping("/{id}/tools")
    public ResponseEntity<List<McpTool>> getMCPServiceTools(@PathVariable("id") String id) {
        long tenantId = McpControllerPresentation.requireTenant();
        String serviceId = McpControllerPresentation.sanitize(id);
        List<McpTool> tools;
        try {
            tools = mcpServiceService.getMCPServiceTools(tenantId, serviceId);
        } catch (BizException e) {
            log.error("Failed to get MCP service tools, service_id={}", serviceId, e);
            throw BizException.of(McpCode.TOOLS_FETCH_FAILED, 500, McpControllerPresentation.rawMessage(e, errorRenderer));
        }
        return McpControllerPresentation.ok(tools);
    }

    /** 权限 Viewer+。 */
    @GetMapping("/{id}/resources")
    public ResponseEntity<List<McpResource>> getMCPServiceResources(@PathVariable("id") String id) {
        long tenantId = McpControllerPresentation.requireTenant();
        String serviceId = McpControllerPresentation.sanitize(id);
        List<McpResource> resources;
        try {
            resources = mcpServiceService.getMCPServiceResources(tenantId, serviceId);
        } catch (BizException e) {
            log.error("Failed to get MCP service resources, service_id={}", serviceId, e);
            throw BizException.of(McpCode.RESOURCES_FETCH_FAILED, 500, McpControllerPresentation.rawMessage(e, errorRenderer));
        }
        return McpControllerPresentation.ok(resources);
    }
    private List<McpServiceResponse> mcpServiceResponses(long tenantId, List<McpService> services) {
        List<McpServiceResponse> resp = McpServiceResponse.listOf(services, McpControllerPresentation.canViewIntegrationSecrets());
        if (services.isEmpty()) {
            return resp;
        }
        Map<Long, McpMetadataSummary> summaries;
        try {
            summaries = mcpServiceService.listMCPMetadataSummaries(tenantId, services);
        } catch (RuntimeException e) {
            log.error("Failed to list MCP metadata summaries, tenant_id={}", tenantId, e);
            return resp;
        }
        McpServiceResponse.attachCatalogs(resp, services, summaries);
        return resp;
    }
    /** SSH 校验：出站 URL 必须在白名单/公网范围内 */
    private void validateServiceUrlForSsrf(String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        try {
            ssrfGuard.validateURLForSSRF(url);
        } catch (SsrfGuard.SsrfException e) {
            log.warn("SSRF validation failed for MCP service URL", e);
            throw BizException.of(McpCode.SSRF_BLOCKED, 400, "MCP service URL");
        }
    }
    /** 只取字符串值：非字符串值丢弃 */
    private static Map<String, String> stringMap(JsonNode node) {
        Map<String, String> out = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> {
            if (entry.getValue().isTextual()) {
                out.put(entry.getKey(), entry.getValue().asText());
            }
        });
        return out;
    }
}
