package com.ragagent.mcp.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.mcp.api.McpCode;
import com.ragagent.mcp.dto.McpMetadata;
import com.ragagent.mcp.dto.McpToolApprovalPolicyRequest;
import com.ragagent.mcp.dto.McpToolApprovalResponse;
import com.ragagent.mcp.dto.RoleVisibility;
import com.ragagent.mcp.dto.UsageInstructionsRequest;
import com.ragagent.mcp.dto.UsageInstructionsResponse;
import com.ragagent.mcp.service.McpMetadataException;
import com.ragagent.mcp.service.McpMetadataService;
import com.ragagent.mcp.service.McpServiceManagement;
import com.ragagent.mcp.service.McpToolApprovalService;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP 服务 HTTP 层。
 *
 * <p><b>路由与所需角色</b>（主会话在 WebConfig 里注册）：</p>
 * <pre>
 * POST   /api/v1/mcp-services                              Admin+
 * GET    /api/v1/mcp-services                              Viewer+
 * GET    /api/v1/mcp-services/{id}                         Viewer+
 * PUT    /api/v1/mcp-services/{id}                         Admin+
 * DELETE /api/v1/mcp-services/{id}                         Admin+
 * POST   /api/v1/mcp-services/{id}/test                    Admin+
 * GET    /api/v1/mcp-services/{id}/tools                   Viewer+
 * GET    /api/v1/mcp-services/{id}/resources               Viewer+
 * GET    /api/v1/mcp-services/{id}/metadata                Viewer+
 * POST   /api/v1/mcp-services/{id}/metadata/refresh        Viewer+（静态鉴权在 handler 内升到 Admin+）
 * POST   /api/v1/mcp-services/{id}/usage-instructions/generate  Admin+
 * GET    /api/v1/mcp-services/{id}/tool-approvals           Viewer+
 * PUT    /api/v1/mcp-services/{id}/tool-approvals/{toolName}  Admin+
 * </pre>
 * <p>CRUD 八端点（create/list/get/update/delete/test/tools/resources）在
 * {@link McpServiceAdminController}；凭据子资源见 {@link McpCredentialsController}；
 * {@code /agent/tool-approvals/{pendingId}} 见 {@link AgentToolApprovalController}（挂在 /agent 组）。</p>
 *
 * <p><b>响应形态</b>：全端点成功响应包统一外壳 {@code {code,message,data}}（{@code @ApiResult}），
 * 创建保持 201（外壳只包 body、不碰状态码），删除无业务数据。</p>
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/mcp-services", "/api/open/v1/mcp-services"})
@Tag(name = "MCP")
public class McpServiceController {

    private static final Logger log = LoggerFactory.getLogger(McpServiceController.class);


    final McpServiceManagement mcpServiceService;
    final McpMetadataService mcpMetadataService;
    final McpToolApprovalService mcpToolApprovalService;
    final SsrfGuard ssrfGuard;
    final ModelCatalogReader modelCatalog;
    final ModelRuntime modelRuntime;
    final ErrorMessageRenderer errorRenderer;

    /** 使用说明生成协作者。 */
    final McpUsageInstructionsGenerator usageGenerator;

    public McpServiceController(McpServiceManagement mcpServiceService,
                                McpMetadataService mcpMetadataService,
                                McpToolApprovalService mcpToolApprovalService,
                                SsrfGuard ssrfGuard,
                                ModelCatalogReader modelCatalog,
                                ModelRuntime modelRuntime,
                                ErrorMessageRenderer errorRenderer) {
        this.mcpServiceService = mcpServiceService;
        this.mcpMetadataService = mcpMetadataService;
        this.mcpToolApprovalService = mcpToolApprovalService;
        this.ssrfGuard = ssrfGuard;
        this.modelCatalog = modelCatalog;
        this.modelRuntime = modelRuntime;
        this.errorRenderer = errorRenderer;
        this.usageGenerator = new McpUsageInstructionsGenerator(mcpServiceService, mcpMetadataService,
                mcpToolApprovalService, modelCatalog, modelRuntime, errorRenderer);
    }




    // ── 目录快照 ─────────────────────────────────────────────────────────

    /** 权限 Viewer+；只读数据库，不连接上游 */
    @GetMapping("/{id}/metadata")
    public ResponseEntity<McpMetadata> getMCPMetadata(@PathVariable("id") String id) {
        return mcpMetadata(id, false);
    }

    /**
     * 权限 Viewer+（静态鉴权在 handler 内升到 Admin+）。
     *
     * <p>路由保持 Viewer+ 是为了让 OAuth 用户在聊天里授权后能存自己的快照；
     * 静态鉴权写的是租户共享快照，故额外要求管理员。</p>
     */
    @PostMapping("/{id}/metadata/refresh")
    public ResponseEntity<McpMetadata> refreshMCPMetadata(@PathVariable("id") String id) {
        return mcpMetadata(id, true);
    }

    private ResponseEntity<McpMetadata> mcpMetadata(String id, boolean refresh) {
        long tenant = McpControllerPresentation.requireTenant();
        String serviceId = McpControllerPresentation.sanitize(id);

        // ⚠️ 服务存在性校验与 Admin 门禁必须**在**重映射 try 之外：
        // 这两处直接抛业务异常后返回，不经过 mcpMetadataAppError。
        // 若把它们放进 try，自己抛出的 403 会被 default 分支改写成 400。
        if (refresh) {
            var service = mcpServiceService.getMCPServiceById(tenant, serviceId);
            if ((service.getAuthConfig() == null || !service.getAuthConfig().isOAuth())
                    && !mayWriteSharedMCPMetadata()) {
throw BizException.of(McpCode.SHARED_REFRESH_ADMIN_REQUIRED, 403);
            }
        }

        McpMetadata snapshot;
        try {
            snapshot = refresh
                    ? mcpMetadataService.refreshMCPMetadata(tenant, serviceId)
                    : mcpMetadataService.getMCPMetadata(tenant, serviceId);
        } catch (RuntimeException e) {
            log.error("MCP metadata {} failed, service_id={}", refresh ? "refresh" : "read",
                    serviceId, e);
            throw mcpMetadataAppError(e, refresh);
        }
        // 从未同步 → 裸 JSON null（Spring 对 null body 会发空正文，故显式给 NullNode）
        return ResponseEntity.ok(snapshot);
    }

    /**
     * 静态鉴权目录的额外门禁。
     *
     * <p>API key 已经过了 manage-MCP 能力校验（直接放行）；Java 目前没有 API key
     * 主体，故只剩「系统管理员」与「Admin+ 角色」两条——这是**收紧**，不会放行更多。</p>
     */
    private static boolean mayWriteSharedMCPMetadata() {
        if (TenantContext.isSystemAdmin()) {
            return true;
        }
        return RoleVisibility.roleFromContext().hasPermission(TenantRole.ADMIN);
    }

    /** 目录快照异常 → 业务码异常的映射 */
    static BizException mcpMetadataAppError(RuntimeException err, boolean refresh) {
        if (err instanceof McpMetadataException me) {
            return switch (me.kind()) {
                case SERVICE_NOT_FOUND -> BizException.of(McpCode.SERVICE_NOT_FOUND, 404);
                case PRINCIPAL_REQUIRED -> BizException.of(McpCode.METADATA_PRINCIPAL_REQUIRED, 401);
                case STORAGE_UNAVAILABLE -> BizException.of(McpCode.METADATA_STORAGE_UNAVAILABLE, 503);
                // 上游要求 OAuth 授权：文案在工厂里定（可操作），refresh/read 两条路径一致。
                // 别让它落到 OTHER 的通用文案——那正是 点检的问题。
                case OAUTH_REQUIRED -> me;
                case CONNECTION_CHANGED -> BizException.of(McpCode.METADATA_CONNECTION_CHANGED, 409);
                case TOO_LARGE, INVALID_TOOLS -> BizException.of(McpCode.METADATA_INVALID_OR_TOO_LARGE, 400);
                case OTHER -> refresh
                        ? BizException.of(McpCode.METADATA_REFRESH_FAILED, 400)
                        : BizException.of(McpCode.METADATA_READ_FAILED, 500);
            };
        }
        return refresh
                ? BizException.of(McpCode.METADATA_REFRESH_FAILED, 400)
                : BizException.of(McpCode.METADATA_READ_FAILED, 500);
    }


    @PostMapping("/{id}/usage-instructions/generate")
    public ResponseEntity<UsageInstructionsResponse> generateMCPUsageInstructions(
            @PathVariable("id") String id,
            @RequestBody(required = false) UsageInstructionsRequest request) {
        return usageGenerator.generateMCPUsageInstructions(id, request);
    }

    /** 薄委托：见 {@link McpUsageInstructionsGenerator#mcpUsageExcerpt}。 */
    static String mcpUsageExcerpt(String value, int limit) {
        return McpUsageInstructionsGenerator.mcpUsageExcerpt(value, limit);
    }

    // ── 工具审批策略 ─────────────────────────────────────────────────────

    /** 权限 Viewer+。 */
    @GetMapping("/{id}/tool-approvals")
    public ResponseEntity<List<McpToolApprovalResponse>> listMCPToolApprovals(@PathVariable("id") String id) {
        long tenantId = McpControllerPresentation.requireTenant();
        String serviceId = McpControllerPresentation.sanitize(id);
        List<McpToolApprovalResponse> out;
        try {
            out = mcpToolApprovalService.listByService(tenantId, serviceId).stream()
                    .map(McpToolApprovalResponse::from).toList();
        } catch (RuntimeException e) {
            // 区分"服务不存在"与内部错误，让客户端拿到准确状态码而不是一概 404
            if (isNotFound(e)) {
                if (e instanceof BizException be) {
                    throw be;
                }
                throw BizException.of(McpCode.TOOL_POLICY_SERVICE_NOT_FOUND, 404);
            }
            log.error("Failed to list MCP tool approvals, service_id={}", serviceId, e);
            throw BizException.of(McpCode.TOOL_POLICY_LIST_FAILED, 500);
        }
        // 列表返回裸数组（不再是 {data:[...],success:true}）
        return ResponseEntity.ok(out);
    }

    /**
     * 权限 Admin+。
     *
     * <p>路由名沿用历史上"只设审批"的端点；现在同时支持 enabled。
     * 两个字段至少提供一个，省略的字段保持原值。</p>
     */
    @PutMapping("/{id}/tool-approvals/{toolName}")
    public ApiResponse<Void> setMCPToolApproval(@PathVariable("id") String id,
                                                @PathVariable("toolName") String toolName,
                                                @RequestBody(required = false) McpToolApprovalPolicyRequest body) {
        long tenantId = McpControllerPresentation.requireTenant();
        String serviceId = McpControllerPresentation.sanitize(id);
        if (body == null) {
            throw BizException.of(FrameworkCode.JSON_EMPTY_BODY, 400);
        }
        // 路径参数已由框架做过 URL 解码；这里不要再解一次，
        // 否则名字里带字面 "%" 的工具名会被破坏。
        if (body.requireApproval() == null && body.enabled() == null) {
            throw BizException.of(McpCode.TOOL_POLICY_FIELD_REQUIRED, 400);
        }
        try {
            mcpToolApprovalService.setPolicy(tenantId, serviceId, toolName,
                    body.requireApproval(), body.enabled());
        } catch (RuntimeException e) {
            if (isNotFound(e)) {
                if (e instanceof BizException be) {
                    throw be;
                }
                throw BizException.of(McpCode.TOOL_POLICY_SERVICE_NOT_FOUND, 404);
            }
            throw BizException.of(McpCode.TOOL_POLICY_LIST_FAILED, 500);
        }
        // 策略写入是无业务数据的受理回执
        return ApiResponse.ok();   // 204 退役 ⇒ 200 + 外壳
    }

    // ── 工具方法 ─────────────────────────────────────────────────────────


    /** 判别"服务不存在"类错误：带码异常按 HTTP 语义，无码异常按诊断文本兜底 */
    private static boolean isNotFound(RuntimeException e) {
        if (e instanceof BizException be) {
            return be.appError().httpCode() == 404;
        }
        return e.getMessage() != null && e.getMessage().contains("not found");
    }



}
