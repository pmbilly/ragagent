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
 * 租户 KV 配置分发（GET/PUT {@code /tenants/kv/{key}}，独立控制器）：
 * 动态 key 分发走 {@code TenantConfigurationService}；角色下限（GET=Viewer+、
 * PUT=Admin+）在路由策略组按路径配置。租户隔离依赖活动租户上下文（Key/路径不携带租户 id）。
 *
 * <p>响应保持动态形状（各 key 的配置结构不同），VO 化归类型化收尾批。</p>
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
    public Object getTenantConfig(@PathVariable String key, HttpServletRequest request) {
        return configurationService.getTenantKV(key, request.getHeader("Accept-Language"));
    }

    @PutMapping("/api/admin/v1/tenants/kv/{key}")
    public Object updateTenantConfig(@PathVariable String key,
                                 @Schema(description = "Tenant KV config (snake_case keys; shape depends on key)",
                                         type = "object")
                                 @RequestBody(required = false) JsonNode body) {
        return configurationService.updateTenantKV(key, body);
    }
}
