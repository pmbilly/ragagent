package com.ragagent.auth.system.controller;

import com.ragagent.auth.api.RiskControlConfigPort;
import com.ragagent.auth.api.TenantCode;
import com.ragagent.auth.system.dto.RiskControlConfigRequest;
import com.ragagent.auth.system.dto.RiskControlConfigView;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.web.ApiResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台风控预算配置（系统管理员）：按租户读写四档 token 预算与请求次数上限。
 *
 * <p>租金覆盖存 {@code tenants.risk_control_config}；未覆盖的键沿 {@code system_settings}
 * 全局默认。0 = 不限。</p>
 */
@RestController
@ApiResult
@Tag(name = "System Risk Control")
public class SystemRiskControlController {

    private final RiskControlConfigPort configPort;

    public SystemRiskControlController(RiskControlConfigPort configPort) {
        this.configPort = configPort;
    }

    /** 读租户生效配置；租户不存在 404。 */
    @GetMapping("/api/admin/v1/system/risk-control/tenants/{id}")
    public ResponseEntity<RiskControlConfigView> get(@PathVariable("id") String rawId) {
        long id = IdCodec.required(rawId, "id");
        if (!configPort.exists(id)) {
            throw BizException.of(TenantCode.TENANT_NOT_FOUND, 404);
        }
        return ResponseEntity.ok(RiskControlConfigView.from(configPort.resolve(id)));
    }

    /** 写租户覆盖（全量替换）；租户不存在 404。 */
    @PutMapping("/api/admin/v1/system/risk-control/tenants/{id}")
    public ResponseEntity<RiskControlConfigView> update(@PathVariable("id") String rawId,
                                                        @RequestBody(required = false) RiskControlConfigRequest request) {
        long id = IdCodec.required(rawId, "id");
        RiskControlConfigRequest body = request == null
                ? new RiskControlConfigRequest(null, null, null, null, null, null, null) : request;
        configPort.update(id, body.toConfig());
        return ResponseEntity.ok(RiskControlConfigView.from(configPort.resolve(id)));
    }
}
