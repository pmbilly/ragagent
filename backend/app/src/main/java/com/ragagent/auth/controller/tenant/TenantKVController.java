package com.ragagent.auth.controller.tenant;

import com.ragagent.auth.service.tenant.TenantConfigurationService;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.DynamicJsonBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 租户 KV 配置分发（GET/PUT {@code /tenants/kv/{key}}，独立控制器）：
 * 动态 key 分发走 {@code TenantConfigurationService}；角色下限（GET=Viewer+、
 * PUT=Admin+）在路由策略组按路径配置。租户隔离依赖活动租户上下文（Key/路径不携带租户 id）。
 *
 * <p>各 key 的配置结构不同：动态叶子经 {@link DynamicJsonBody} 直出，不改线格式。</p>
 */
@RestController
@ApiResult
@Tag(name = "Auth")
public class TenantKVController {

    private final TenantConfigurationService configurationService;

    public TenantKVController(TenantConfigurationService configurationService) {
        this.configurationService = configurationService;
    }

    @GetMapping("/api/admin/v1/tenants/kv/{key}")
    public DynamicJsonBody getTenantConfig(@PathVariable String key, HttpServletRequest request) {
        return DynamicJsonBody.of(configurationService.getTenantKV(key, request.getHeader("Accept-Language")));
    }

    @PutMapping("/api/admin/v1/tenants/kv/{key}")
    public DynamicJsonBody updateTenantConfig(@PathVariable String key,
                                 @RequestBody(required = false) DynamicJsonBody body) {
        return DynamicJsonBody.of(configurationService.updateTenantKV(key, body == null ? null : body.value()));
    }
}
