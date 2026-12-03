package com.ragagent.auth.controller.tenant;

import com.ragagent.auth.dto.tenant.CreateTenantRequest;
import com.ragagent.auth.dto.tenant.TenantCreateRespVo;
import com.ragagent.auth.dto.tenant.TenantListResponse;
import com.ragagent.auth.dto.tenant.TenantResponse;
import com.ragagent.auth.dto.tenant.TenantRowView;
import com.ragagent.auth.dto.tenant.TenantSearchResponse;
import com.ragagent.auth.dto.tenant.UpdateTenantRequest;
import com.ragagent.auth.service.tenant.TenantCreationService;
import com.ragagent.auth.service.tenant.TenantManagementService;
import com.ragagent.auth.service.tenant.TenantService;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跨空间租户目录（目录/CRUD 路由；KV 分发已拆 {@link TenantKVController}）：
 *
 * <ul>
 *   <li>GET  /tenants       —— 调用者活动空间单元素列表</li>
 *   <li>GET  /tenants/all   —— 全量租户列表，viewer 形态裁剪</li>
 *   <li>GET  /tenants/search —— 分页搜索 + keyword/tenant_id</li>
 *   <li>POST /tenants       —— 创建：自助/超管双路径、配额、
 *       owner 引导、tenantless 回填、auto_create_api_key 兼容</li>
 *   <li>GET/PUT/DELETE /tenants/{id} —— 读取/更新/删除</li>
 * </ul>
 *
 * <p>三个协作者（{@link TenantCreationService} / {@link TenantManagementService} /
 * {@code TenantConfigurationService}）由 Spring 容器管理、构造器注入；本控制器只做
 * HTTP 形态（状态码、信封、请求绑定），不承载业务编排。</p>
 *
 * <p>跨空间守卫（all/search）在 {@code RoutePolicyInterceptor.addCrossTenantRule}；
 * KV 的角色下限（GET=Viewer+、PUT=Admin+）在 {@code WebConfig}。</p>
 */
@RestController
@ApiResult
@Tag(name = "Auth")
public class TenantCatalogController {

    private final TenantCreationService creationService;
    private final TenantManagementService managementService;
    private final TenantService tenantService;

    public TenantCatalogController(TenantCreationService creationService,
                                   TenantManagementService managementService,
                                   TenantService tenantService) {
        this.creationService = creationService;
        this.managementService = managementService;
        this.tenantService = tenantService;
    }

    @PostMapping("/api/admin/v1/tenants")
    @ResponseStatus(HttpStatus.CREATED)
    public TenantCreateRespVo createTenant(
            @NonNullBody @RequestBody @Valid CreateTenantRequest request) {
        return creationService.createTenant(request);
    }

    @GetMapping("/api/admin/v1/tenants")
    public TenantListResponse listTenants() {
        return new TenantListResponse(managementService.listTenants());
    }

    /** GET /tenants/search —— 分页 + keyword/tenantId（裸分页形态 {items,total,page,pageSize}）。 */
    @GetMapping("/api/admin/v1/tenants/search")
    public TenantSearchResponse searchTenants(
            @org.springframework.web.bind.annotation.RequestParam(value = "keyword", required = false) String keyword,
            @org.springframework.web.bind.annotation.RequestParam(value = "tenantId", required = false) String tenantId,
            @org.springframework.web.bind.annotation.RequestParam(value = "page", defaultValue = "1") int page,
            @org.springframework.web.bind.annotation.RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        Long parsedTenantId = IdCodec.optional(tenantId, "tenantId");
        var result = tenantService.searchTenants(keyword == null ? "" : keyword,
                parsedTenantId == null ? 0 : parsedTenantId, page, pageSize);
        return TenantSearchResponse.from(result, page, pageSize);
    }

    /** GET /tenants/all —— 全量目录（跨空间访问权由守卫组承担；无分页）。 */
    @GetMapping("/api/admin/v1/tenants/all")
    public List<TenantRowView> listAllTenants() {
        return tenantService.searchTenants("", 0, 0, 0).items();
    }

    @GetMapping("/api/admin/v1/tenants/{id}")
    public TenantResponse getTenant(@PathVariable("id") String id) {
        return managementService.getTenant(id);
    }

    @PutMapping("/api/admin/v1/tenants/{id}")
    public TenantResponse updateTenant(@PathVariable("id") String id,
                                       @RequestBody(required = false) @Valid UpdateTenantRequest request) {
        return managementService.updateTenant(id, request);
    }

    @DeleteMapping("/api/admin/v1/tenants/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTenant(@PathVariable("id") String id) {
        managementService.deleteTenant(id);
    }
}
