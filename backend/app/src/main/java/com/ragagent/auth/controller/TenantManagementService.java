package com.ragagent.auth.controller;

import com.ragagent.auth.api.TenantCode;
import com.ragagent.auth.dto.TenantResponse;
import com.ragagent.auth.dto.TenantRowView;
import com.ragagent.auth.dto.UpdateTenantRequest;
import com.ragagent.auth.service.TenantService;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * tenants CRUD 协作者（自 {@link TenantCatalogController} 拆出）：单空间列表、读取/更新/删除。
 * 持门面回引取 tenantService。
 */
final class TenantManagementService {

    private final TenantService tenantService;

    TenantManagementService(TenantService tenantService) {
        this.tenantService = tenantService;
    }

    // ── tenants CRUD 4 条 ───────────────────────────────────────────────────

    /**
     * GET /tenants：返回**调用者活动空间**的单元素
     * 列表（不是全量目录——全量在 /tenants/all）。上下文无租户 → 401
     * "Authentication required"。本路由**无角色门**（只有全局 Auth）。
     */
    public Map<String, Object> listTenants() {
        Long tenantId = TenantContext.currentTenantId();
        TenantRowView tenant = tenantId == null || tenantId == 0 ? null : tenantService.getTenantById(tenantId);
        if (tenant == null) {
            throw BizException.of(TenantCode.MANAGE_AUTH_REQUIRED, 401);
        }
        List<TenantResponse> items = new ArrayList<>();
        items.add(TenantResponse.from(tenant, contextRoleHasAdmin()));
        return Map.of("items", items);
    }

    /**
     * GET /tenants/{id}。URL :id 的合法性由
     * PathTenantMatch 在中间件层先行校验/拒绝（handler 里的 "Invalid workspace ID"
     * 400 是不可达死代码）；租户缺失 → 500 "Failed to retrieve workspace"
     * details "record not found"（仓储层错误不是 AppError）。
     */
    public TenantResponse getTenant(@PathVariable("id") String id) {
        TenantRowView tenant = loadTenantOr500(Long.parseLong(id.trim()), TenantCode.RETRIEVE_FAILED);
        return TenantResponse.from(tenant, contextRoleHasAdmin());
    }

    /**
     * PUT /tenants/{id}：白名单只开 name/description
     *（可空类型区分"未携带"与"显式空串"）。name trim 后空 → 400 "name cannot be blank"；
     * 其余复用 kv 分发器的 500 形态。
     */
    public TenantResponse updateTenant(@PathVariable("id") String id,
                                            @RequestBody(required = false) UpdateTenantRequest req) {
        UpdateTenantRequest body = req == null ? new UpdateTenantRequest(null, null) : req;
        TenantRowView existing = loadTenantOr500(Long.parseLong(id.trim()), TenantCode.MANAGE_LOAD_FAILED);

        if (body.name() != null) {
            String trimmed = TenantRequestValidator.trimGo(body.name());
            if (trimmed.isEmpty()) {
                throw BizException.of(TenantCode.NAME_BLANK, 400);
            }
            existing.setName(trimmed);
        }
        if (body.description() != null) {
            existing.setDescription(TenantRequestValidator.trimGo(body.description()));
        }

        try {
            tenantService.updateTenant(existing);
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BizException(AppError.of(TenantCode.UPDATE_FAILED, 500)
                    .withDetails(e.getMessage()));
        }
        return TenantResponse.from(existing, contextRoleHasAdmin());
    }


    /**
     * DELETE /tenants/{id}：repo 层软删成员+租户、
     * 删不存在的 id 同样成功 → 204。
     */
    public org.springframework.http.ResponseEntity<Void> deleteTenant(@PathVariable("id") String id) {
        try {
            tenantService.deleteTenant(Long.parseLong(id.trim()));
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BizException(AppError.of(TenantCode.DELETE_FAILED, 500)
                    .withDetails(e.getMessage()));
        }
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    /** GET/PUT 共用：租户缺失 → 500 + details "record not found"（仓储错误原文透传）。 */
    private static DomainCode loadFailedCode(String message) {
        return "Failed to retrieve workspace".equals(message)
                ? TenantCode.RETRIEVE_FAILED : TenantCode.MANAGE_LOAD_FAILED;
    }

    private TenantRowView loadTenantOr500(long id, DomainCode code) {
        TenantRowView tenant = tenantService.getTenantById(id);
        if (tenant == null) {
            throw new BizException(AppError.of(code, 500).withDetails("record not found"));
        }
        return tenant;
    }

    /** 秘密字段是否输出 = 当前上下文角色 ≥ admin。 */
    private static boolean contextRoleHasAdmin() {
        return TenantRole.fromString(TenantContext.currentRole()).hasPermission(TenantRole.ADMIN);
    }
}
