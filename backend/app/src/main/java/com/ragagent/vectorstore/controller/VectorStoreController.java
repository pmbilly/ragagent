package com.ragagent.vectorstore.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.retrieval.api.ConnectionConfig;
import com.ragagent.retrieval.api.IndexConfig;
import com.ragagent.retrieval.api.VectorStoreCatalogApi;
import com.ragagent.vectorstore.api.VectorStoreCode;
import com.ragagent.vectorstore.assembler.VectorStoreAssembler;
import com.ragagent.vectorstore.config.EnvVectorStores;
import com.ragagent.vectorstore.controller.vo.VectorStoreRespVo;
import com.ragagent.vectorstore.controller.vo.VectorStoreTestRespVo;
import com.ragagent.vectorstore.controller.vo.VectorStoreTypeVo;
import com.ragagent.vectorstore.dto.CreateStoreRequest;
import com.ragagent.vectorstore.dto.TestStoreRequest;
import com.ragagent.vectorstore.dto.UpdateStoreRequest;
import com.ragagent.vectorstore.dto.VectorStoreResponse;
import com.ragagent.vectorstore.service.VectorStoreConfigService;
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
 * 向量库管理端（8 条路由；读 Viewer+ / 写与测试 Admin+）。
 *
 * <p>env store（__env_* 前缀）是**路径判定先于存在性**：PUT/DELETE 对任何 __env_*
 * id 一律 400 readonly（即使该 id 不存在）；GET /test 则先查 env 表 → 404。
 * 本部署 RETRIEVE_DRIVER 未配置 → env 列表恒空（部署状态，golden 钉住）。</p>
 *
 * <p><b>响应形态（统一外壳 {@code {code,message,data}}，见 docs/api/README.md）</b>：
 * 成功体一律外壳（列表/对象进 {@code data}；创建返 201，删除返 200 + 外壳，不用 204）；
 * 错误体同形（{@code {code,message,data}}），**HTTP 状态码随语义**（404/400/401…）。</p>
 *
 * <p>错误一律由 {@code BizException(AppError…)} 交给全局处理器，与其他域同形；
 * 服务端错误返回真实 HTTP 状态（4xx），前端按 reject 分支处理。</p>
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/vector-stores", "/api/open/v1/vector-stores"})
@Tag(name = "Vector Store")
public class VectorStoreController {

    private final VectorStoreConfigService service;
    private final VectorStoreCatalogApi catalog;

    public VectorStoreController(VectorStoreConfigService service, VectorStoreCatalogApi catalog) {
        this.service = service;
        this.catalog = catalog;
    }

    // ── 端点 ───────────────────────────────────────────────────────────

    @GetMapping("/types")
    public ResponseEntity<List<VectorStoreTypeVo>> listStoreTypes() {
        return ResponseEntity.ok(VectorStoreAssembler.toTypeVoList(catalog.descriptors()));
    }

    @PostMapping("/test")
    public ResponseEntity<VectorStoreTestRespVo> testStoreRaw(
            @NonNullBody @RequestBody @Valid TestStoreRequest request) {
        requireTenant(); // 调用即鉴权（未认证会抛 TenantMissing）；返回值本方法不用
        // ConnectionConfig 的必填校验不在 controller 做（嵌套结构校验行为不触发），
        // 直接落到引擎必填校验。
        String version = service.testRawConnection(request.engineType(), request.connectionConfig());
        return ResponseEntity.ok(new VectorStoreTestRespVo(version == null ? "" : version));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<VectorStoreRespVo> createStore(
            @NonNullBody @RequestBody @Valid CreateStoreRequest request) {
        long tenantId = requireTenant();
        var created = service.createResponse(tenantId, request.name(), request.engineType(),
                request.connectionConfig() == null ? new ConnectionConfig() : request.connectionConfig(),
                request.indexConfig() == null ? new IndexConfig() : request.indexConfig());
        return ResponseEntity.status(HttpStatus.CREATED).body(VectorStoreAssembler.toVo(created));
    }

    /** env stores 在前、DB stores 在后（合并顺序固定） */
    @GetMapping
    public ResponseEntity<List<VectorStoreRespVo>> listStores() {
        long tenantId = requireTenant();
        return ResponseEntity.ok(VectorStoreAssembler.toVoList(service.listResponses(tenantId)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<VectorStoreRespVo> getStore(@PathVariable("id") String id) {
        long tenantId = requireTenant();
        VectorStoreResponse response = service.getResponse(tenantId, id);
        if (response == null) {
            throw notFoundPure();
        }
        return ResponseEntity.ok(VectorStoreAssembler.toVo(response));
    }

    @PutMapping("/{id}")
    public ResponseEntity<VectorStoreRespVo> updateStore(@PathVariable("id") String id,
            @NonNullBody @RequestBody @Valid UpdateStoreRequest request) {
        long tenantId = requireTenant();
        if (EnvVectorStores.isEnvStoreId(id)) {
            throw readonlyEnv();
        }
        if (service.getResponse(tenantId, id) == null) {
            throw notFoundPure();
        }
        VectorStoreResponse result = service.updateNameResponse(tenantId, id, request.name());
        if (result == null) {
            throw notFoundPure();
        }
        return ResponseEntity.ok(VectorStoreAssembler.toVo(result));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteStore(@PathVariable("id") String id) {
        long tenantId = requireTenant();
        if (EnvVectorStores.isEnvStoreId(id)) {
            throw readonlyEnv();
        }
        if (service.getResponse(tenantId, id) == null) {
            throw notFoundPure();
        }
        service.delete(tenantId, id);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/test")
    public ResponseEntity<VectorStoreTestRespVo> testStoreById(@PathVariable("id") String id) {
        long tenantId = requireTenant();
        String version = service.testResponse(tenantId, id);
        if (version == null) {
            throw notFoundPure();
        }
        return ResponseEntity.ok(new VectorStoreTestRespVo(version));
    }

    // ── 内部 ───────────────────────────────────────────────────────────

    private static long requireTenant() {
        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null || tenantId == 0) {
            throw BizException.of(VectorStoreCode.UNAUTHORIZED, 401);
        }
        return tenantId;
    }

    /** env store 只读 → 400（原为私有 ReadonlyEnvStore + 纯字符串体）。 */
    private static BizException readonlyEnv() {
        return BizException.of(VectorStoreCode.ENV_READONLY, 400);
    }

    /** 404 → BizException(VectorStoreCode.NOT_FOUND)（原为私有 PureNotFound + 纯字符串体）。 */
    private static BizException notFoundPure() {
        return BizException.of(VectorStoreCode.NOT_FOUND, 404);
    }
}
