package com.ragagent.initialization.controller;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.DynamicJsonBody;
import com.ragagent.initialization.api.InitializationCode;
import com.ragagent.initialization.dto.EmbeddingTestResponse;
import com.ragagent.initialization.dto.FabriTagsResponse;
import com.ragagent.initialization.dto.FabriTextRequest;
import com.ragagent.initialization.dto.FabriTextResponse;
import com.ragagent.initialization.dto.ModelAvailabilityResponse;
import com.ragagent.initialization.dto.ModelTestRequest;
import com.ragagent.initialization.dto.MultimodalTestResponse;
import com.ragagent.initialization.dto.TextRelationRequest;
import com.ragagent.initialization.dto.TextRelationResponse;
import com.ragagent.initialization.service.InitializationConfigService;
import com.ragagent.initialization.service.ModelConnectivityTestService;
import com.ragagent.initialization.service.TextExtractionTestService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * initialization 路由：KB 配置读写 + 未保存模型的连通性预检 + 文本抽取。
 * 守卫：JWT 侧 Viewer+/Admin+、API-Key 全部 manage_models(fullAccess)。
 *
 * <p>Ollama 管理端点已归 {@code /api/v1/models/ollama/**}（模型域）。
 * 模型的创建/修改只走模型主资源（{@code /api/v1/models/**}，Admin+，凭据脱敏）。</p>
 *
 * <p>守卫层次（golden 钉死顺序，不能重排）：</p>
 * <ol>
 *   <li>GET：KBAccessRead → {@code kbGuard.requireKbAccess}（缺失→404 "knowledge base
 *       not found" 信封、跨租户→403 信封——「知识库不存在」的业务文案在同租户路径
 *       不可达，录到的 404 全是中间件文案）。</li>
 *   <li>PUT：OwnedKBOrAdminFromKbIDParam（缺失→404 守卫文案；存在但非创建者且非
 *       Admin+ → 403 纯字符串）→ KBAccessWrite → handler。</li>
 * </ol>
 *
 * <p>降级路径：PUT 的 storageBackendId 解析分支（StorageBackendResolver）未实现（见 HANDOFF 11.1 第 3 条）——
 * 现场景全走 provider 兼容投影。</p>
 */
@RestController
@ApiResult
@Tag(name = "Initialization")
public class InitializationController {


    private final InitializationConfigService configService;
    private final ModelConnectivityTestService modelTest;
    private final TextExtractionTestService textTest;

    public InitializationController(InitializationConfigService configService,
            ModelConnectivityTestService modelTest,
            TextExtractionTestService textTest) {
        this.configService = configService;
        this.modelTest = modelTest;
        this.textTest = textTest;
    }

    @GetMapping("/api/admin/v1/initialization/config/{kbId}")
    public ResponseEntity<DynamicJsonBody> getConfig(@PathVariable("kbId") String kbId) {
        return ResponseEntity.ok(DynamicJsonBody.of(configService.getConfig(kbId)));
    }

    @PutMapping("/api/admin/v1/initialization/config/{kbId}")
    public ResponseEntity<DynamicJsonBody> updateConfig(@PathVariable("kbId") String kbId,
            @RequestBody(required = false) DynamicJsonBody body) {
        return ResponseEntity.ok(DynamicJsonBody.of(
                configService.updateConfig(kbId, body == null ? null : body.value())));
    }

    @PostMapping("/api/admin/v1/initialization/remote/check")
    public ResponseEntity<ModelAvailabilityResponse> remoteCheck(@RequestBody(required = false) ModelTestRequest request) {
        requireTestBody(request);
        return ResponseEntity.ok(modelTest.remoteCheck(request));
    }

    @PostMapping("/api/admin/v1/initialization/embedding/test")
    public ResponseEntity<EmbeddingTestResponse> embeddingTest(@RequestBody(required = false) ModelTestRequest request) {
        requireTestBody(request);
        return ResponseEntity.ok(modelTest.embeddingTest(request));
    }

    @PostMapping("/api/admin/v1/initialization/rerank/check")
    public ResponseEntity<ModelAvailabilityResponse> rerankCheck(@RequestBody(required = false) ModelTestRequest request) {
        requireTestBody(request);
        return ResponseEntity.ok(modelTest.rerankCheck(request));
    }

    @PostMapping("/api/admin/v1/initialization/asr/check")
    public ResponseEntity<ModelAvailabilityResponse> asrCheck(@RequestBody(required = false) ModelTestRequest request) {
        requireTestBody(request);
        return ResponseEntity.ok(modelTest.asrCheck(request));
    }

    @PostMapping("/api/admin/v1/initialization/multimodal/test")
    public ResponseEntity<MultimodalTestResponse> multimodalTest(
            @RequestParam(value = "vlmModel", required = false) String vlmModel,
            @RequestParam(value = "vlmBaseUrl", required = false) String vlmBaseUrl,
            @RequestParam(value = "vlmInterfaceType", required = false) String vlmInterfaceType,
            @RequestParam(value = "storageType", required = false) String storageType,
            @RequestParam(value = "cosSecretId", required = false) String cosSecretId,
            @RequestParam(value = "cosSecretKey", required = false) String cosSecretKey,
            @RequestParam(value = "cosRegion", required = false) String cosRegion,
            @RequestParam(value = "cosBucketName", required = false) String cosBucketName,
            @RequestParam(value = "cosAppId", required = false) String cosAppId,
            @RequestParam(value = "minioBucketName", required = false) String minioBucketName,
            @RequestParam(value = "chunkSize", required = false) String chunkSizeRaw,
            @RequestParam(value = "chunkOverlap", required = false) String chunkOverlapRaw,
            @RequestParam(value = "separators", required = false) String separatorsRaw,
            @RequestParam(value = "image", required = false) org.springframework.web.multipart.MultipartFile image) {
        return ResponseEntity.ok(modelTest.multimodalTest(vlmModel, vlmBaseUrl, vlmInterfaceType, storageType, cosSecretId, cosSecretKey, cosRegion, cosBucketName, cosAppId, minioBucketName, chunkSizeRaw, chunkOverlapRaw, separatorsRaw, image));
    }

    @PostMapping("/api/admin/v1/initialization/extract/text-relation")
    public ResponseEntity<TextRelationResponse> extractTextRelations(
            @RequestBody(required = false) TextRelationRequest request) {
        if (request == null) {
            throw BizException.of(InitializationCode.TEXT_EXTRACT_PARAMS_INVALID, 400);
        }
        return ResponseEntity.ok(textTest.extractTextRelations(request));
    }

    @PostMapping("/api/admin/v1/initialization/extract/fabri-tag")
    public ResponseEntity<FabriTagsResponse> fabriTag() {
        return ResponseEntity.ok(textTest.fabriTag());
    }

    @PostMapping("/api/admin/v1/initialization/extract/fabri-text")
    public ResponseEntity<FabriTextResponse> fabriText(@RequestBody(required = false) FabriTextRequest request) {
        if (request == null) {
            throw BizException.of(InitializationCode.FABRI_PARAMS_INVALID, 400);
        }
        return ResponseEntity.ok(textTest.fabriText(request));
    }

    /** 连通性预检的空体/缺 modelName 语义与旧绑定一致。 */
    private static void requireTestBody(ModelTestRequest request) {
        if (request == null) {
            throw new BizException(AppError.of(FrameworkCode.JSON_EMPTY_BODY, 400));
        }
        if (request.modelName().isEmpty()) {
            throw BizException.of(InitializationCode.MODEL_NAME_REQUIRED, 400);
        }
    }

    // ── multipart 解析失败兜底（controller 侧） ──


    /** 非致命 multipart 解析错误。 */
    @org.springframework.web.bind.annotation.ExceptionHandler(
            org.springframework.web.multipart.MultipartException.class)
    public ResponseEntity<Void> multipartParseFailure() {
        throw BizException.of(InitializationCode.FORM_PARSE_FAILED, 400);
    }

}
