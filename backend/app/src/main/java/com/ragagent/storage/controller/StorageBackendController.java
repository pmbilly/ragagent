package com.ragagent.storage.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.storage.api.StorageCode;
import com.ragagent.storage.assembler.StorageBackendAssembler;
import com.ragagent.storage.config.StorageAllowList;
import com.ragagent.storage.controller.vo.StorageBackendListRespVo;
import com.ragagent.storage.controller.vo.StorageBackendRespVo;
import com.ragagent.storage.dto.StorageBackendRequest;
import com.ragagent.storage.dto.StorageConnectionTestResponse;
import com.ragagent.storage.service.StorageBackendReadService;
import com.ragagent.storage.service.StorageBackendService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 存储后端管理面：9 条路由；读 Viewer+ / 写与测试 Admin+。
 *
 * <p>**全 AppError 信封**（与 wsp/vs 的纯字符串 404 刻意不同）：404 = code 1003。
 * PUT **先绑 body 再进 service**（与 wsp 的 ownership-first 相反——
 * 未知 id + 坏 body 落 400 EOF）。TestRaw/TestByID 的连通失败是 **200** +
 * {@code {"success":false,"error":清洗后文案}}（storageTestErrorMessage：AppError 取
 * message、其余经 SanitizeStorageConnectivityError 映射）；校验/SSRF 失败走信封
 * （1000/1010）。storage handler **不校验租户缺失**（tenantId=0 时 list 为空、
 * get 404）。</p>
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/storage-backends", "/api/open/v1/storage-backends"})
@Tag(name = "Storage")
public class StorageBackendController {

    private final StorageBackendService service;
    private final StorageBackendReadService readService;
    private final StorageAllowList allowList;

    public StorageBackendController(StorageBackendService service,
                                    StorageBackendReadService readService,
                                    StorageAllowList allowList) {
        this.service = service;
        this.readService = readService;
        this.allowList = allowList;
    }

    @GetMapping("/types")
    public ResponseEntity<List<String>> types() {
        return ResponseEntity.ok(allowList.allowedList());
    }

    @PostMapping("/test")
    public ResponseEntity<StorageConnectionTestResponse> testRaw(
            @NonNullBody @RequestBody @Valid StorageBackendRequest request) {
        long tenantId = tenantId();
        return ResponseEntity.ok(readService.testRawResponse(
                tenantId, request.name(), request.provider(), request.config(), request.status()));
    }

    /** 创建后端：201 + 裸资源。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<StorageBackendRespVo> create(
            @NonNullBody @RequestBody @Valid StorageBackendRequest request) {
        long tenantId = tenantId();
        return ResponseEntity.status(HttpStatus.CREATED).body(StorageBackendAssembler.INSTANCE.toVo(
                readService.createResponse(
                        tenantId, request.name(), request.provider(), request.config(), request.status())));
    }

    /** 列表 = {items, defaultStorageBackendId}（游标外的附加字段形态）。 */
    @GetMapping
    public ResponseEntity<StorageBackendListRespVo> list() {
        long tenantId = tenantId();
        return ResponseEntity.ok(new StorageBackendListRespVo(
                StorageBackendAssembler.INSTANCE.toVoList(readService.listResponses(tenantId)),
                tenantId == 0 ? null : service.tenantDefaultBackendId(tenantId)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<StorageBackendRespVo> get(@PathVariable("id") String id) {
        long tenantId = tenantId();
        var backend = readService.getResponse(tenantId, id);
        if (backend == null) {
            throw BizException.of(StorageCode.NOT_FOUND, 404);
        }
        return ResponseEntity.ok(StorageBackendAssembler.INSTANCE.toVo(backend));
    }

    @PutMapping("/{id}")
    public ResponseEntity<StorageBackendRespVo> update(@PathVariable("id") String id,
            @NonNullBody @RequestBody @Valid StorageBackendRequest request) {
        long tenantId = tenantId();
        // 先绑定请求体再进 service（未知 id + 坏 body → 400，非 404）
        var updated = readService.updateResponse(
                tenantId, id, request.name(), request.provider(), request.config(), request.status());
        if (updated == null) {
            throw BizException.of(StorageCode.NOT_FOUND, 404);
        }
        return ResponseEntity.ok(StorageBackendAssembler.INSTANCE.toVo(updated));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable("id") String id) {
        service.delete(tenantId(), id);
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    @PutMapping("/{id}/default")
    public ApiResponse<Void> setDefault(@PathVariable("id") String id) {
        service.setDefault(tenantId(), id);
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    @PostMapping("/{id}/test")
    public ResponseEntity<StorageConnectionTestResponse> testById(@PathVariable("id") String id) {
        long tenantId = tenantId();
        StorageConnectionTestResponse result = readService.testByIdResponse(tenantId, id);
        if (result == null) {
            throw BizException.of(StorageCode.NOT_FOUND, 404);
        }
        return ResponseEntity.ok(result);
    }

    // ── 内部 ───────────────────────────────────────────────────────────

    private static long tenantId() {
        Long tenantId = TenantContext.currentTenantId();
        return tenantId == null ? 0 : tenantId;
    }
}
