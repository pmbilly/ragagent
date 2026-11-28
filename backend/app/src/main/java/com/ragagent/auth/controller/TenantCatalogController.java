package com.ragagent.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.auth.api.KnowledgeBaseProvisioner;
import com.ragagent.auth.api.SystemSettingGateway;
import com.ragagent.auth.apikey.service.ApiKeyAdminAdapter;
import com.ragagent.auth.dto.CreateTenantRequest;
import com.ragagent.auth.dto.TenantCreateRespVo;
import com.ragagent.auth.dto.TenantResponse;
import com.ragagent.auth.dto.TenantRowView;
import com.ragagent.auth.dto.UpdateTenantRequest;
import com.ragagent.auth.service.TenantMemberService;
import com.ragagent.auth.service.TenantService;
import com.ragagent.auth.service.UserService;
import com.ragagent.framework.config.TenantProperties;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.storage.config.StorageAllowList;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跨空间租户目录 + KV 配置分发器（五条路由）：
 *
 * <ul>
 *   <li>GET  /tenants/all     —— 全量租户列表，viewer 形态裁剪</li>
 *   <li>GET  /tenants/search  —— 分页搜索 + keyword/tenant_id</li>
 *   <li>POST /tenants         —— 创建：自助/超管双路径、配额、
 *       owner 引导、tenantless 回填、auto_create_api_key 兼容</li>
 *   <li>GET/PUT /tenants/kv/{key} —— KV 分发器，6 个 DB-backed key
 *       + GET prompt-templates（PromptTemplateCatalog 装载 vendored
 *       yaml + 本地化；PUT 分发器不支持该 key → 400）</li>
 * </ul>
 *
 * <p>跨空间守卫（all/search）在 {@code RoutePolicyInterceptor.addCrossTenantRule}；
 * 角色下限（kv GET=Viewer+、PUT=Admin+）在 {@code WebConfig}；
 * 三条敏感 key 的 admin 门在本类 {@code canViewIntegrationSecrets()}。</p>
 */
@RestController
@ApiResult
@Tag(name = "Auth")
public class TenantCatalogController {
    final TenantService tenantService;
    final TenantMemberService memberService;
    final UserService userService;
    final SystemSettingGateway systemSettingService;
    final ApiKeyAdminAdapter apiKeyAdmin;
    final KnowledgeBaseProvisioner knowledgeProvisioner;
    final TenantProperties tenantProperties;
    final SsrfGuard ssrfGuard;
    final StorageAllowList storageAllowList;

    /** 创建租户协作者。 */
    final TenantCreationService creationService;

    /** tenants CRUD 协作者。 */
    final TenantManagementService managementService;

    /** KV 配置分发协作者。 */
    final TenantConfigurationService configurationService;

    public TenantCatalogController(TenantService tenantService,
                                   TenantMemberService memberService,
                                   UserService userService,
                                   SystemSettingGateway systemSettingService,
                                   ApiKeyAdminAdapter apiKeyAdmin,
                                   KnowledgeBaseProvisioner knowledgeProvisioner,
                                   TenantProperties tenantProperties,
                                   SsrfGuard ssrfGuard,
                                   StorageAllowList storageAllowList) {
        this.tenantService = tenantService;
        this.memberService = memberService;
        this.userService = userService;
        this.systemSettingService = systemSettingService;
        this.apiKeyAdmin = apiKeyAdmin;
        this.knowledgeProvisioner = knowledgeProvisioner;
        this.tenantProperties = tenantProperties;
        this.ssrfGuard = ssrfGuard;
        this.storageAllowList = storageAllowList;
        this.creationService = new TenantCreationService(tenantService, memberService, userService,
                systemSettingService, apiKeyAdmin, tenantProperties);
        this.managementService = new TenantManagementService(tenantService);
        this.configurationService = new TenantConfigurationService(tenantService, knowledgeProvisioner, ssrfGuard);
    }

    @PostMapping("/api/v1/tenants")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<TenantCreateRespVo> createTenant(
            @NonNullBody @RequestBody @Valid CreateTenantRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(creationService.createTenant(request));
    }


    @GetMapping("/api/v1/tenants")
    public Map<String, Object> listTenants() {
        return managementService.listTenants();
    }

    /** GET /tenants/search —— 分页 + keyword/tenantId（裸分页形态 {items,total,page,pageSize}）。 */
    @GetMapping("/api/v1/tenants/search")
    public Map<String, Object> searchTenants(
            @org.springframework.web.bind.annotation.RequestParam(value = "keyword", required = false) String keyword,
            @org.springframework.web.bind.annotation.RequestParam(value = "tenantId", required = false) Long tenantId,
            @org.springframework.web.bind.annotation.RequestParam(value = "page", defaultValue = "1") int page,
            @org.springframework.web.bind.annotation.RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        var result = tenantService.searchTenants(keyword == null ? "" : keyword,
                tenantId == null ? 0 : tenantId, page, pageSize);
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("items", result.items());
        body.put("total", result.total());
        body.put("page", page);
        body.put("pageSize", pageSize);
        return body;
    }

    /** GET /tenants/all —— 全量目录（跨空间访问权由守卫组承担；无分页）。 */
    @GetMapping("/api/v1/tenants/all")
    public List<TenantRowView> listAllTenants() {
        return tenantService.searchTenants("", 0, 0, 0).items();
    }

    @GetMapping("/api/v1/tenants/{id}")
    public TenantResponse getTenant(@PathVariable("id") String id) {
        return managementService.getTenant(id);
    }

    @PutMapping("/api/v1/tenants/{id}")
    public ResponseEntity<TenantResponse> updateTenant(@PathVariable("id") String id,
                                            @RequestBody(required = false) @Valid UpdateTenantRequest request) {
        return ResponseEntity.ok(managementService.updateTenant(id, request));
    }

    @DeleteMapping("/api/v1/tenants/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> deleteTenant(@PathVariable("id") String id) {
        return managementService.deleteTenant(id);
    }

    @GetMapping("/api/v1/tenants/kv/{key}")
    public Object getTenantKV(@PathVariable String key,
                              jakarta.servlet.http.HttpServletRequest request) {
        return configurationService.getTenantKV(key, request);
    }

    @PutMapping("/api/v1/tenants/kv/{key}")
    public Object updateTenantKV(@PathVariable String key,
                                 @Schema(description = "Tenant KV config (snake_case keys; shape depends on key)",
                                         type = "object")
                                 @RequestBody(required = false) JsonNode body) {
        return configurationService.updateTenantKV(key, body);
    }

}
