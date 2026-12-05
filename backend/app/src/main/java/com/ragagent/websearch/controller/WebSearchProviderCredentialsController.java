package com.ragagent.websearch.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.websearch.api.WebSearchCode;
import com.ragagent.websearch.controller.vo.WebSearchCredentialsRespVo;
import com.ragagent.websearch.dto.UpdateProviderCredentialsRequest;
import com.ragagent.websearch.service.WebSearchProviderService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * web 搜索 provider 凭据面（两路由 Admin+）。
 *
 * <p>**全 AppError 信封**（与主 controller 的纯字符串 404 刻意不同）：
 * 租户缺失 → 400 "Workspace ID cannot be empty"（不是 401！）；api_key=null 的查询
 * 语义下查不到 provider → 404 code 1003；未知 field → 400（先于 provider 存在性）；
 * 写/清时 provider 缺失 → **500**（"failed to update credentials: ..." /
 * "failed to clear credential: ..."——service 的普通 error 被包成 internal，非 404）。</p>
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/web-search-providers", "/api/open/v1/web-search-providers"})
@Tag(name = "Web Search")
public class WebSearchProviderCredentialsController {

    private final WebSearchProviderService service;

    public WebSearchProviderCredentialsController(WebSearchProviderService service) {
        this.service = service;
    }

    /** PUT 请求：apiKey 为可空——null = 查询状态语义 */
    @PutMapping("/{id}/credentials")
    public ResponseEntity<WebSearchCredentialsRespVo> put(@PathVariable("id") String id,
            @NonNullBody @RequestBody UpdateProviderCredentialsRequest request) {
        long tenantId = tenantId();
        String apiKey = request.apiKey();
        if (apiKey == null) {
            Boolean configured = service.credentialConfigured(tenantId, id);
            if (configured == null) {
                throw BizException.of(WebSearchCode.NOT_FOUND, 404);
            }
            return ResponseEntity.ok(WebSearchCredentialsRespVo.of(configured));
        }
        boolean configured;
        try {
            configured = service.updateCredentials(tenantId, id, apiKey);
        } catch (RuntimeException e) {
            throw BizException.of(WebSearchCode.CREDENTIALS_UPDATE_FAILED, 500,
                    String.valueOf(e.getMessage()));
        }
        return ResponseEntity.ok(WebSearchCredentialsRespVo.of(configured));
    }

    @DeleteMapping("/{id}/credentials/{field}")
    public ApiResponse<Void> deleteField(@PathVariable("id") String id,
            @PathVariable("field") String field) {
        long tenantId = tenantId();
        if (!"apiKey".equals(field)) {
            throw BizException.of(WebSearchCode.UNKNOWN_CREDENTIAL_FIELD, 400, field);
        }
        try {
            service.clearCredential(tenantId, id, field);
        } catch (RuntimeException e) {
            throw BizException.of(WebSearchCode.CREDENTIALS_CLEAR_FAILED, 500,
                    String.valueOf(e.getMessage()));
        }
        return ApiResponse.ok();   // 200 + 外壳（HttpStatus.NO_CONTENT 形态）
    }

    // ── 内部 ───────────────────────────────────────────────────────────

    /** 租户缺失（含 0）→ 400 "Workspace ID cannot be empty"（非 401） */
    private static long tenantId() {
        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null || tenantId == 0) {
            throw BizException.of(WebSearchCode.WORKSPACE_ID_REQUIRED, 400);
        }
        return tenantId;
    }
}
