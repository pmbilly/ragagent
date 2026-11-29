package com.ragagent.storage.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.storage.api.StorageCode;
import com.ragagent.storage.api.StorageConnectivityPort;
import com.ragagent.storage.assembler.StorageEngineAssembler;
import com.ragagent.storage.controller.vo.StorageCheckRespVo;
import com.ragagent.storage.controller.vo.StorageEngineStatusRespVo;
import com.ragagent.storage.dto.StorageEngineCheckRequest;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 存储引擎能力面：状态清单 + 连通性检测。
 *
 * <p>路由从 {@code /api/v1/system/storage-engine-*} 迁来——存储探测是 storage 域的能力，
 * system 只保留"系统信息/能力探测"（capabilities/info）。请求体键名保持 snake：
 * 与租户存储配置 jsonb 同形。</p>
 */
@RestController
@ApiResult
@RequestMapping("/api/admin/v1/storage")
@Tag(name = "Storage")
public class StorageEngineController {

    private final StorageConnectivityPort storageProbe;

    public StorageEngineController(StorageConnectivityPort storageProbe) {
        this.storageProbe = storageProbe;
    }

    @GetMapping("/engine-status")
    public ResponseEntity<StorageEngineStatusRespVo> storageEngineStatus() {
        return ResponseEntity.ok(StorageEngineAssembler.toStatusVo(storageProbe.status(currentTenantId())));
    }

    @PostMapping("/engine-check")
    public ResponseEntity<StorageCheckRespVo> storageEngineCheck(
            @NonNullBody @RequestBody @Valid StorageEngineCheckRequest request) {
        String provider = request.getProvider();
        if (!storageProbe.isAllowed(provider)) {
            throw BizException.of(StorageCode.ENGINE_DISABLED, 403);
        }
        var outcome = storageProbe.check(provider, request.configOf(provider), currentTenantId());
        return ResponseEntity.ok(StorageEngineAssembler.toCheckVo(outcome, false));
    }

    private long currentTenantId() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0 : tid;
    }
}
