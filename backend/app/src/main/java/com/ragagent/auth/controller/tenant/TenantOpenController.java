package com.ragagent.auth.controller.tenant;

import com.ragagent.auth.dto.tenant.CreateTenantRequest;
import com.ragagent.auth.dto.tenant.TenantCreateRespVo;
import com.ragagent.auth.dto.tenant.TenantListResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * open 组的租户目录入口：{@code GET/POST /api/open/v1/tenants}。
 *
 * <p>rebuild-09 MCP 消费清单的 {@code create_tenant}/{@code list_tenants} 两工具
 * 的承载面；直接委托 {@link TenantCatalogController} 同名方法——同一控制器方法、
 * 同一 Service，不复制装配逻辑。租户行级 CRUD 不在 open 面（无 MCP/集成消费，
 * 既有 Key 策略随 WP3c 收敛，见 APIKeyRoutePolicies.registerTenantMemberRoutes）。</p>
 */
@RestController
@RequestMapping("/api/open/v1/tenants")
@ApiResult
public class TenantOpenController {

    private final TenantCatalogController delegate;

    public TenantOpenController(TenantCatalogController delegate) {
        this.delegate = delegate;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TenantCreateRespVo createTenant(
            @NonNullBody @RequestBody @Valid CreateTenantRequest request) {
        return delegate.createTenant(request);
    }

    @GetMapping
    public TenantListResponse listTenants() {
        return delegate.listTenants();
    }
}
