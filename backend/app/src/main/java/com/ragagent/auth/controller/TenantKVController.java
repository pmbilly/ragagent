package com.ragagent.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.auth.service.TenantConfigurationService;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 租户配置子资源（GET/PUT {@code /tenants/{id}/config/{section}}，独立控制器）：
 * 动态 section 分发走 {@code TenantConfigurationService}（section 即原 KV key）；
 * 跨空间守卫由 URL 租户匹配强制（{id} ≠ 活动租户 403），角色下限
 * （GET=Viewer+、PUT=Admin+）在路由策略组按路径配置。
 *
 * <p>响应保持动态形状（各 section 的配置结构不同），VO 化归类型化收尾批。</p>
 */
@RestController
@ApiResult
@Tag(name = "Auth")
public class TenantKVController {

    private final TenantConfigurationService configurationService;

    public TenantKVController(TenantConfigurationService configurationService) {
        this.configurationService = configurationService;
    }

    @GetMapping("/api/admin/v1/tenants/{id}/config/{section}")
    public Object getTenantConfig(@PathVariable String id, @PathVariable String section,
            HttpServletRequest request) {
        return configurationService.getTenantKV(section, request.getHeader("Accept-Language"));
    }

    @PutMapping("/api/admin/v1/tenants/{id}/config/{section}")
    public Object updateTenantConfig(@PathVariable String id, @PathVariable String section,
                                 @Schema(description = "Tenant KV config (snake_case keys; shape depends on key)",
                                         type = "object")
                                 @RequestBody(required = false) JsonNode body) {
        return configurationService.updateTenantKV(section, body);
    }
}
