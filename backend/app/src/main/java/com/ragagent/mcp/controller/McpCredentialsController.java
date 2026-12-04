package com.ragagent.mcp.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.mcp.api.McpCode;
import com.ragagent.mcp.dto.McpCredentialsResponse;
import com.ragagent.mcp.dto.McpCredentialsState;
import com.ragagent.mcp.service.McpServiceManagement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP 服务凭据子资源。把凭据写入从主资源更新里拆出来带来三点收益：
 *
 * <ol>
 *   <li>主 PUT 正文<b>永不</b>携带秘密——从契约层面消灭"掩码值回传覆盖已存密钥"这类 bug，
 *       而不是靠运行时的"看到掩码就保留"防御；</li>
 *   <li>保存 MCP 编辑弹窗（改超时/启用等）不可能误伤或作废一个可用的凭据，
 *       凭据操作显式且原子；</li>
 *   <li>"是否已配置"的元数据搭在主资源响应上（{@code McpServiceResponse.credentials}），
 *       不需要额外的 GET 端点——这里只有 PUT 和 DELETE。</li>
 * </ol>
 *
 * <p><b>攻击面收敛</b>：本控制器<b>只</b>持有 {@link McpServiceManagement}，
 * 构造签名刻意不接受任何其它依赖。</p>
 *
 * <p>路由（WebConfig 注册，均 Admin+）：
 * {@code PUT /api/v1/mcp-services/{id}/credentials}、
 * {@code DELETE /api/v1/mcp-services/{id}/credentials/{field}}。</p>
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/mcp-services", "/api/open/v1/mcp-services"})
@Tag(name = "MCP")
public class McpCredentialsController {

    private static final Logger log = LoggerFactory.getLogger(McpCredentialsController.class);

    private final McpServiceManagement svc;
    private final ErrorMessageRenderer errorRenderer;

    public McpCredentialsController(McpServiceManagement svc, ErrorMessageRenderer errorRenderer) {
        this.svc = svc;
        this.errorRenderer = errorRenderer;
    }

    /**
     * PUT /credentials 的请求体。
     *
     * <p>两个字段都是包装类型，以便 handler 区分
     * "未提供"（保持原值）与"提供了但为空串"（空操作；要删除请用 DELETE）。
     * 非空值替换已存的秘密。</p>
     */
    public record McpCredentialsPutRequest(
            String apiKey,
            String token) {
    }

    /**
     * 写入（创建或替换）一个或多个凭据字段，并触发连接回收，
     * 使下一次上游调用立即用上新凭据 — Admin+。
     */
    @PutMapping("/{id}/credentials")
    public ResponseEntity<McpCredentialsResponse> put(@PathVariable("id") String id,
                                 @RequestBody(required = false) McpCredentialsPutRequest req) {
        long tenantId = requireTenant();
        String serviceId = LogSanitizer.sanitize(id);
        if (req == null) {
            req = new McpCredentialsPutRequest(null, null);
        }

        // 无事可做——但不报 400（这是良性的空操作）：读出当前状态原样返回，
        // 客户端会把它当成一次正常的保存。
        if (req.apiKey() == null && req.token() == null) {
            McpCredentialsState state;
            try {
                state = svc.credentialsState(tenantId, serviceId);
            } catch (RuntimeException e) {
                throw BizException.of(McpCode.SERVICE_NOT_FOUND, 404);
            }
            return ok(McpCredentialsResponse.of(
                    state.apiKeyConfigured(), state.tokenConfigured()));
        }

        McpCredentialsState state;
        try {
            state = svc.updateCredentialsState(tenantId, serviceId, req.apiKey(), req.token());
        } catch (RuntimeException e) {
            log.error("failed to update credentials, service_id={}", serviceId, e);
            throw BizException.of(McpCode.CREDENTIALS_UPDATE_FAILED, 500, rawMessage(e, errorRenderer));
        }
        return ok(McpCredentialsResponse.of(
                state.apiKeyConfigured(), state.tokenConfigured()));
    }

    /**
     * 删除单个凭据字段。可识别的字段只有 {@code apiKey} 与 {@code token}（路径值与
     * JSON 键同为 camelCase——它镜像的是响应里 credentials 映射的键名）；
     * 成功回 200 + {@code ApiResponse} 外壳（即使该字段本来就是空的——幂等）— Admin+。
     */
    @DeleteMapping("/{id}/credentials/{field}")
    public ApiResponse<Void> deleteField(@PathVariable("id") String id,
                                         @PathVariable("field") String field) {
        long tenantId = requireTenant();
        String serviceId = LogSanitizer.sanitize(id);
        if (!"apiKey".equals(field) && !"token".equals(field)) {
            // 字段名白名单：只认这两个，其它值一律拒绝
throw BizException.of(McpCode.UNKNOWN_CREDENTIAL_FIELD, 400, LogSanitizer.sanitize(field));
        }
        try {
            svc.clearMCPCredential(tenantId, serviceId, field);
        } catch (RuntimeException e) {
            log.error("failed to clear credential, service_id={}, field={}", serviceId, field, e);
            throw BizException.of(McpCode.CREDENTIALS_CLEAR_FAILED, 500, rawMessage(e, errorRenderer));
        }
        return ApiResponse.ok();   // 204 退役 ⇒ 200 + 外壳
    }

    private static long requireTenant() {
        Long tenantId = TenantContext.currentTenantId();
        long value = tenantId == null ? 0L : tenantId;
        if (value == 0) {
            throw BizException.of(McpCode.WORKSPACE_ID_REQUIRED, 400);
        }
        return value;
    }

    /** 与 {@link McpControllerPresentation#rawMessage} 同口径：带码异常按 en-US 渲染。 */
    private static String rawMessage(RuntimeException e, ErrorMessageRenderer renderer) {
        return McpControllerPresentation.rawMessage(e, renderer);
    }

    /** 成功响应：裸对象（不带 {data,success} 信封）。 */
    private static ResponseEntity<McpCredentialsResponse> ok(McpCredentialsResponse body) {
        return ResponseEntity.ok(body);
    }
}
