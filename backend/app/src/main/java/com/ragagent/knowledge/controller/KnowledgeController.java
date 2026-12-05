package com.ragagent.knowledge.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.error.LocalizedText;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.security.SsrfGuard;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.DynamicJsonBody;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.assembler.KnowledgeAssembler;
import com.ragagent.knowledge.controller.vo.KnowledgeListRespVo;
import com.ragagent.knowledge.controller.vo.KnowledgeRespVo;
import com.ragagent.knowledge.dto.doc.CreateFromUrlRequest;
import com.ragagent.knowledge.dto.doc.CreateManualRequest;
import com.ragagent.knowledge.dto.doc.KnowledgeResponse;
import com.ragagent.knowledge.dto.doc.UpdateKnowledgeRequest;
import com.ragagent.knowledge.dto.doc.UpdateManualRequest;
import com.ragagent.knowledge.service.access.KnowledgeRouteGuards;
import com.ragagent.knowledge.service.document.DocumentImportService;
import com.ragagent.knowledge.service.document.DocumentQueryService;
import com.ragagent.knowledge.service.management.KnowledgeFileService;
import com.ragagent.knowledge.service.management.KnowledgeFolderService;
import com.ragagent.knowledge.storage.LocalStorageService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 知识文档创建/查询主面：创建（文件/URL/手工）、列表/详情/批量取、文件夹与文档内容更新。
 * 解析生命周期（重析/取消/进度 span/摘要）在 {@link KnowledgeProcessController}；
 * 下载/预览/图片信息在 {@link KnowledgeFileController}；删除与清空在
 * {@link KnowledgeMaintenanceController}；运营操作面（搜索/批量/搬移/标签）在
 * {@link KnowledgeOperationsController}。
 *
 * <p>守卫链经 {@link KnowledgeRouteGuards}（全局缺失 404 大写 K → [ownership 403
 * 纯字符串] → KB 访问 404/403）；重复文档 409 为特殊信封
 * （code/data/message/success），不走全局错误处理器。</p>
 */
@RestController
@ApiResult
@RequestMapping("/api/admin/v1")
@Tag(name = "Knowledge")
public class KnowledgeController {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeController.class);
    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final DocumentImportService documentImport;
    private final DocumentQueryService documentQuery;
    private final KnowledgeFolderService folderService;
    private final KnowledgeFileService fileService;
    private final KnowledgeRouteGuards guards;
    private final SsrfGuard ssrfGuard;

    public KnowledgeController(DocumentImportService documentImport,
                               DocumentQueryService documentQuery,
                               KnowledgeFolderService folderService,
                               KnowledgeFileService fileService,
                               KnowledgeRouteGuards guards,
                               SsrfGuard ssrfGuard) {
        this.documentImport = documentImport;
        this.documentQuery = documentQuery;
        this.folderService = folderService;
        this.fileService = fileService;
        this.guards = guards;
        this.ssrfGuard = ssrfGuard;
    }

    /**
     * multipart 上传文档（同步受理，异步解析）。
     *
     * <p>返回 201 与新文档视图；真正的"解析 → 分块 → 向量化"由后台流水线执行，
     * 前端凭响应里的 {@code parseStatus} 与进度接口跟进。</p>
     *
     * <p>{@code processConfig} 中的逐文档覆盖（分块/解析引擎/图谱抽取/图片 OCR/推荐问题）
     * 整体写入 {@code metadata.processOverrides}，解析与收尾时优先于 KB 级配置
     * （消费点见 {@link com.ragagent.knowledge.service.document.ProcessOverridesResolver}）。</p>
     */
    @PostMapping("/knowledge-bases/{id}/knowledge/file")
    public ResponseEntity<KnowledgeRespVo> createFromFile(
            @PathVariable("id") String kbId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "fileName", required = false) String fileName,
            @RequestParam(value = "metadata", required = false) String metadataJson,
            @RequestParam(value = "tagIds", required = false) String tagIds,
            @RequestParam(value = "channel", required = false) String channel,
            @RequestParam(value = "processConfig", required = false) String processConfigJson)
            throws IOException {
        log.info("Start creating knowledge from file, KB: {}", kbId);
        JsonNode customMetadata = KnowledgeRouteGuards.parseJsonParam(MAPPER, metadataJson, "metadata");
        // 逐文档处理覆盖：整体落 metadata.processOverrides，解析时优先于 KB 级配置；
        // 解析失败按「未传」处理，不阻断上传。
        JsonNode processConfig = KnowledgeRouteGuards.parseJsonParam(MAPPER, processConfigJson, "processConfig");
        byte[] content = LocalStorageService.readAll(file.getInputStream());
        var k = documentImport.createFromFile(
                kbId, content,
                fileName != null && !fileName.isEmpty() ? fileName : file.getOriginalFilename(),
                fileName, customMetadata, processConfig, channel);
        return ResponseEntity.status(HttpStatus.CREATED).body(KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(k)));
    }

    /** 从 URL 创建：SSRF 校验先行。 */
    @PostMapping("/knowledge-bases/{id}/knowledge/url")
    public ResponseEntity<KnowledgeRespVo> createFromUrl(
            @PathVariable("id") String kbId,
            @Valid @NonNullBody @RequestBody CreateFromUrlRequest req) {
        log.info("Start creating knowledge from URL, KB: {}", kbId);
        try {
            ssrfGuard.validateURLForSSRF(req.url());
        } catch (SsrfGuard.SsrfException e) {
            throw BizException.of(KnowledgeCode.URL_SSRF_BLOCKED, 400,
                    "URL " + req.url());
        }
        var k = documentImport.createFromUrl(kbId, req.url(),
                req.fileName(), req.fileType(), req.title(), req.channel());
        return ResponseEntity.status(HttpStatus.CREATED).body(KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(k)));
    }

    /** 手工创建纯文本文档。 */
    @PostMapping("/knowledge-bases/{id}/knowledge/manual")
    public ResponseEntity<KnowledgeRespVo> createManual(
            @PathVariable("id") String kbId,
            @Valid @NonNullBody @RequestBody CreateManualRequest req) {
        log.info("Start creating manual knowledge, KB: {}", kbId);
        var k = documentImport.createManual(kbId, req.title(),
                req.content() == null ? "" : req.content(),
                req.status() == null ? "" : req.status(),
                req.channel());
        return ResponseEntity.status(HttpStatus.CREATED).body(KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(k)));
    }

    /** 知识库内文档分页列表：{@code {items, page, pageSize, total}}。 */
    @GetMapping("/knowledge-bases/{id}/knowledge")
    public ResponseEntity<KnowledgeListRespVo> listKnowledge(
            @PathVariable("id") String kbId,
            @RequestParam(value = "page", defaultValue = "1") long page,
            @RequestParam(value = "pageSize", defaultValue = "20") long pageSize,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "parseStatus", required = false) String parseStatus,
            @RequestParam(value = "fileType", required = false) String fileType,
            @RequestParam(value = "folderPath", required = false) String folderPath) {
        log.info("Start listing knowledge, KB: {}", kbId);
        if (page < 1) {
            throw BizException.of(KnowledgeCode.PAGE_POSITIVE, 400);
        }
        if (pageSize < 1 || pageSize > 1000) {
            throw BizException.of(KnowledgeCode.PAGE_SIZE_RANGE, 400);
        }
        boolean folderPresent = folderPath != null;
        var result = documentQuery.listKnowledge(IdCodec.required(kbId, "knowledge_base_id"),
                        page, pageSize, keyword, parseStatus, fileType, folderPath, folderPresent);
        List<KnowledgeResponse> items = result.items().stream()
                .map(KnowledgeResponse::from)
                .toList();
        return ResponseEntity.ok(new KnowledgeListRespVo(
                KnowledgeAssembler.toVoList(items, x -> KnowledgeAssembler.INSTANCE.toVo(x)),
                page, pageSize, result.total()));
    }

    /** 文件夹树（结构由数据驱动，保持不透明 JSON 载荷）。 */
    @GetMapping("/knowledge-bases/{id}/knowledge/folders")
    public ResponseEntity<DynamicJsonBody> listFolders(
            @PathVariable("id") String kbId) {
        return ResponseEntity.ok(DynamicJsonBody.of(folderService.folderTree(kbId)));
    }

    @GetMapping("/knowledge/{id}")
    public ResponseEntity<KnowledgeRespVo> getKnowledge(@PathVariable("id") String id) {
        log.info("Start retrieving knowledge, ID: {}", id);
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, false);
        return ResponseEntity.ok(KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(
                documentQuery.getKnowledge(IdCodec.required(safeId, "knowledge_id")))));
    }

    /**
     * 按 ID 批量取文档（直接返回数组；查不到的 ID 静默省略）。
     *
     * <p>query 绑定：{@code ids} required（{@code "ids="} → {@code [""]} 通过绑定，
     * 服务层查不到行 → 空数组）。</p>
     */
    @GetMapping("/knowledge/batch")
    public ResponseEntity<List<KnowledgeRespVo>> getKnowledgeBatch(
            @RequestParam(value = "ids", required = false) List<String> ids,
            @RequestParam(value = "kbId", required = false) String kbId) {
        long callerTenant = KnowledgeRouteGuards.tenantId();
        if (callerTenant == 0) {
            throw BizException.of(FrameworkCode.UNAUTHORIZED, 401);
        }
        if (ids == null) {
            throw new BizException(AppError.of(FrameworkCode.VALIDATION, 400)
                    .withDetails(LocalizedText.of(KnowledgeCode.DETAIL_FIELD_REQUIRED, "ids")));
        }
        var knowledges = LogSanitizer.sanitize(kbId == null ? "" : kbId).isEmpty()
                ? documentQuery.getKnowledgeBatchWithSharedAccess(callerTenant,
                        parseIds(ids)).stream()
                        .map(KnowledgeResponse::from)
                        .map(x -> KnowledgeAssembler.INSTANCE.toVo(x)).toList()
                : filteredKnowledgeBatch(callerTenant, ids, kbId);
        return ResponseEntity.ok(knowledges);
    }

    @PutMapping("/knowledge/manual/{id}")
    public ResponseEntity<KnowledgeRespVo> updateManualKnowledge(
            @PathVariable("id") String id,
            @Valid @NonNullBody @RequestBody UpdateManualRequest req) {
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, true);
        var k = fileService.updateManualKnowledge(safeId,
                req.title(), req.content(), req.status(), req.channel());
        return ResponseEntity.ok(KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(k)));
    }

    /** 守卫链 + 部分更新（更新字段集合见 {@link UpdateKnowledgeRequest}）。 */
    /** 文档部分更新（更新字段集合见 {@link UpdateKnowledgeRequest}）。 */
    @PutMapping("/knowledge/{id}")
    public ResponseEntity<KnowledgeRespVo> updateKnowledge(
            @PathVariable("id") String id,
            @RequestBody(required = false) UpdateKnowledgeRequest request) {
        log.info("Start updating knowledge, ID: {}", id);
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, true);
        var k = fileService.updateKnowledge(safeId, request);
        return ResponseEntity.ok(KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(k)));
    }

    private List<KnowledgeRespVo> filteredKnowledgeBatch(long tenant, List<String> ids,
            String kbId) {
        String safeKbId = LogSanitizer.sanitize(kbId);
        guards.batchAccessChecks(safeKbId);
        return documentQuery.getKnowledgeBatch(tenant, parseIds(ids)).stream()
                .filter(k -> safeKbId.equals(IdCodec.format(k.getKnowledgeBaseId())))
                .map(KnowledgeResponse::from)
                .map(x -> KnowledgeAssembler.INSTANCE.toVo(x))
                .toList();
    }

    private String requireKnowledgeId(String id) {
        String safeId = LogSanitizer.sanitize(id);
        if (safeId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_ID_REQUIRED, 400);
        }
        return safeId;
    }

    private static List<Long> parseIds(List<String> ids) {
        return ids == null ? List.of() : ids.stream()
                .map(id -> IdCodec.optional(id, "knowledge_id"))
                .filter(Objects::nonNull)
                .toList();
    }
}
