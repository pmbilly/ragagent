package com.ragagent.initialization.controller;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.web.ApiResult;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;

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
 * <p>降级路径：PUT 的 storageBackendId 解析分支（StorageBackendResolver）未实现——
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

    /** 模型探针响应包装：kind 决定哪个成员非空（五个旧端点合一后的判别联合）。 */
    public record ModelProbeResponse(String kind, ModelAvailabilityResponse availability,
                                     EmbeddingTestResponse embedding, MultimodalTestResponse multimodal) {
    }

    /**
     * POST /system/model-probes —— 五个旧探针端点合一（rebuild-03）。
     * kind ∈ CHAT/EMBEDDING/RERANK/ASR 走 JSON 体（ModelTestRequest），
     * kind=MULTIMODAL 走 multipart 参数；响应按 kind 只填对应成员。
     */
    @PostMapping("/api/admin/v1/system/model-probes")
    public ResponseEntity<ModelProbeResponse> modelProbe(
            @RequestParam("kind") String kind,
            @RequestBody(required = false) ModelTestRequest request,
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
            @RequestParam(value = "image", required = false) MultipartFile image) {
        String k = kind == null ? "" : kind.trim().toUpperCase();
        return switch (k) {
            case "CHAT" -> {
                requireTestBody(request);
                yield ResponseEntity.ok(new ModelProbeResponse("CHAT", modelTest.remoteCheck(request), null, null));
            }
            case "EMBEDDING" -> {
                requireTestBody(request);
                yield ResponseEntity.ok(new ModelProbeResponse("EMBEDDING", null, modelTest.embeddingTest(request), null));
            }
            case "RERANK" -> {
                requireTestBody(request);
                yield ResponseEntity.ok(new ModelProbeResponse("RERANK", modelTest.rerankCheck(request), null, null));
            }
            case "ASR" -> {
                requireTestBody(request);
                yield ResponseEntity.ok(new ModelProbeResponse("ASR", modelTest.asrCheck(request), null, null));
            }
            case "MULTIMODAL" -> ResponseEntity.ok(new ModelProbeResponse("MULTIMODAL", null, null,
                    modelTest.multimodalTest(vlmModel, vlmBaseUrl, vlmInterfaceType, storageType, cosSecretId,
                            cosSecretKey, cosRegion, cosBucketName, cosAppId, minioBucketName,
                            chunkSizeRaw, chunkOverlapRaw, separatorsRaw, image)));
            default -> throw BizException.of(InitializationCode.TEXT_EXTRACT_PARAMS_INVALID, 400);
        };
    }

    /** 抽取探针响应包装：kind 决定哪个成员非空（三个旧端点合一后的判别联合）。 */
    public record ExtractionProbeResponse(String kind, TextRelationResponse textRelation,
                                          FabriTagsResponse fabriTag, FabriTextResponse fabriText) {
    }

    /** POST /system/extraction-probes —— 三个旧抽取端点合一（rebuild-03）。 */
    @PostMapping("/api/admin/v1/system/extraction-probes")
    public ResponseEntity<ExtractionProbeResponse> extractionProbe(
            @RequestParam("kind") String kind,
            @RequestBody(required = false) TextRelationRequest textRelationRequest,
            @RequestBody(required = false) FabriTextRequest fabriTextRequest) {
        String k = kind == null ? "" : kind.trim().toUpperCase();
        return switch (k) {
            case "TEXT_RELATION" -> {
                if (textRelationRequest == null) {
                    throw BizException.of(InitializationCode.TEXT_EXTRACT_PARAMS_INVALID, 400);
                }
                yield ResponseEntity.ok(new ExtractionProbeResponse("TEXT_RELATION",
                        textTest.extractTextRelations(textRelationRequest), null, null));
            }
            case "FABRI_TAG" -> ResponseEntity.ok(new ExtractionProbeResponse("FABRI_TAG",
                    null, textTest.fabriTag(), null));
            case "FABRI_TEXT" -> {
                if (fabriTextRequest == null) {
                    throw BizException.of(InitializationCode.FABRI_PARAMS_INVALID, 400);
                }
                yield ResponseEntity.ok(new ExtractionProbeResponse("FABRI_TEXT",
                        null, null, textTest.fabriText(fabriTextRequest)));
            }
            default -> throw BizException.of(InitializationCode.TEXT_EXTRACT_PARAMS_INVALID, 400);
        };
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
            MultipartException.class)
    public ResponseEntity<Void> multipartParseFailure() {
        throw BizException.of(InitializationCode.FORM_PARSE_FAILED, 400);
    }

}
