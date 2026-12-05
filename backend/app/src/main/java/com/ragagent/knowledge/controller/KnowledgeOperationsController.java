package com.ragagent.knowledge.controller;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.error.LocalizedText;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.api.chunk.KnowledgeParseStatus;
import com.ragagent.knowledge.assembler.KnowledgeAssembler;
import com.ragagent.knowledge.controller.vo.BatchTaskRespVo;
import com.ragagent.knowledge.controller.vo.FolderMoveRespVo;
import com.ragagent.knowledge.controller.vo.KnowledgeMoveProgressRespVo;
import com.ragagent.knowledge.controller.vo.KnowledgeSearchRespVo;
import com.ragagent.knowledge.controller.vo.MoveKnowledgeRespVo;
import com.ragagent.knowledge.controller.vo.ReparseTaskDataRespVo;
import com.ragagent.knowledge.dto.BatchDeleteRequest;
import com.ragagent.knowledge.dto.KnowledgeSearchScope;
import com.ragagent.knowledge.dto.chunk.BatchReparseRequest;
import com.ragagent.knowledge.dto.doc.KnowledgeResponse;
import com.ragagent.knowledge.dto.doc.MoveKnowledgeRequest;
import com.ragagent.knowledge.dto.doc.MoveToFolderRequest;
import com.ragagent.knowledge.dto.doc.RenameFolderRequest;
import com.ragagent.knowledge.dto.tag.KnowledgeTagBatchRequest;
import com.ragagent.knowledge.service.access.KnowledgeRouteGuards;
import com.ragagent.knowledge.service.dispatch.KnowledgeTaskIdCodec;
import com.ragagent.knowledge.service.document.DocumentQueryService;
import com.ragagent.knowledge.service.management.KnowledgeBatchOpsService;
import com.ragagent.knowledge.service.management.KnowledgeCloneService;
import com.ragagent.knowledge.service.management.KnowledgeFolderService;
import com.ragagent.knowledge.service.management.KnowledgeMoveService;
import com.ragagent.knowledge.service.management.KnowledgeTagBatchService;
import com.ragagent.knowledge.service.query.KnowledgeSearchService;
import com.ragagent.knowledge.support.KnowledgePaths;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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

/**
 * 知识文档运营操作面：跨库搜索、批量删除/重析、批量标签、跨 KB 搬移与进度、
 * 文件夹移动/重命名。批处理路由的 KB 访问 + ownership（信封形态）经
 * {@link KnowledgeRouteGuards#batchAccessChecks}；搬移的行级校验（归属/状态/搬移中）
 * 语义照既有契约，错误文案与顺序不能调整。
 */
@RestController
@ApiResult
@RequestMapping("/api/admin/v1")
@Tag(name = "Knowledge")
public class KnowledgeOperationsController {


    private final KnowledgeSearchService searchService;
    private final KnowledgeTagBatchService tagBatchService;
    private final DocumentQueryService documentQuery;
    private final KnowledgeBatchOpsService batchOpsService;
    private final KnowledgeFolderService folderService;
    private final KnowledgeMoveService moveService;
    private final KnowledgeRouteGuards guards;

    public KnowledgeOperationsController(KnowledgeSearchService searchService,
                                  KnowledgeTagBatchService tagBatchService,
                                  DocumentQueryService documentQuery,
                                  KnowledgeBatchOpsService batchOpsService,
                                  KnowledgeFolderService folderService,
                                  KnowledgeMoveService moveService,
                                  KnowledgeRouteGuards guards) {
        this.searchService = searchService;
        this.tagBatchService = tagBatchService;
        this.documentQuery = documentQuery;
        this.batchOpsService = batchOpsService;
        this.folderService = folderService;
        this.moveService = moveService;
        this.guards = guards;
    }

    // ── 跨库搜索 ─────────────────────────────────────────────────────────

    /**
     * 跨库搜索（Viewer，无 KB 守卫——范围由调用方决定）：keyword/?query 双参 →
     * recent 判空 → offset/limit 校验 → file_types → API-Key 白名单。空 keyword
     * 只在显式 recent=true 时合法。
     */
    @GetMapping("/knowledge/search")
    public ResponseEntity<KnowledgeSearchRespVo> searchKnowledge(
            @RequestParam(value = "keyword", required = false) String keywordParam,
            @RequestParam(value = "query", required = false) String queryParam,
            @RequestParam(value = "recent", required = false) String recentParam,
            @RequestParam(value = "offset", required = false) String offsetParam,
            @RequestParam(value = "limit", required = false) String limitParam,
            @RequestParam(value = "fileTypes", required = false) String fileTypesParam) {
        // 非法 recent 值静默为 false
        boolean recent = Boolean.parseBoolean(recentParam == null ? "false" : recentParam.trim());
        String keyword = keywordParam == null ? "" : keywordParam;
        if (keyword.isEmpty()) {
            keyword = queryParam == null ? "" : queryParam;
        }
        if (keyword.trim().isEmpty() && !recent) {
            throw BizException.of(KnowledgeCode.SEARCH_KEYWORD_REQUIRED, 400);
        }
        keyword = keyword.trim();
        int offset = 0;
        int limit = 20;
        if (offsetParam != null && !offsetParam.trim().isEmpty()) {
            Integer v = parseIntStrict(offsetParam.trim());
            if (v == null || v < 0) {
                throw BizException.of(KnowledgeCode.OFFSET_INVALID, 400);
            }
            offset = v;
        }
        if (limitParam != null && !limitParam.trim().isEmpty()) {
            Integer v = parseIntStrict(limitParam.trim());
            if (v == null || v < 1 || v > 100) {
                throw BizException.of(KnowledgeCode.LIMIT_RANGE, 400);
            }
            limit = v;
        }
        List<String> fileTypes = new ArrayList<>();
        if (fileTypesParam != null && !fileTypesParam.isEmpty()) {
            for (String ft : fileTypesParam.split(",")) {
                String t = ft.trim();
                if (!t.isEmpty()) {
                    fileTypes.add(t);
                }
            }
        }
        KnowledgeSearchService.SearchOutcome outcome;
        var scope = APIKeyScopeContext.current();
        if (scope != null && scope.isKnowledgeBaseRestricted()) {
            // 受限 API Key 的搜索范围 = 白名单 KB（本租户）
            List<KnowledgeSearchScope> scopes = new ArrayList<>();
            long tid = KnowledgeRouteGuards.tenantId();
            for (String kbId : scope.knowledgeBaseIds()) {
                scopes.add(new KnowledgeSearchScope(tid,
                        IdCodec.required(kbId, "knowledge_base_id")));
            }
            outcome = searchService.searchKnowledgeInScopes(scopes, keyword, offset, limit, fileTypes);
        } else {
            outcome = searchService.searchKnowledge(keyword, offset, limit, fileTypes);
        }
        return ResponseEntity.ok(new KnowledgeSearchRespVo(
                KnowledgeAssembler.toVoList(
                        outcome.knowledges().stream().map(KnowledgeResponse::from).toList(),
                        x -> KnowledgeAssembler.INSTANCE.toVo(x)),
                outcome.hasMore(), outcome.total()));
    }

    private static Integer parseIntStrict(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ── 批量标签 ─────────────────────────────────────────────────────────

    /** body 携带可选 kb_id；缺省时从首条 knowledge 推导授权 KB（handler 层守卫）。 */
    @PutMapping("/knowledge/tags")
    public ApiResponse<Void> updateKnowledgeTagBatch(
            @Valid @NonNullBody @RequestBody KnowledgeTagBatchRequest req) {
        if (KnowledgeRouteGuards.tenantId() == 0) {
            throw BizException.of(FrameworkCode.UNAUTHORIZED, 401);
        }
        String kbId = LogSanitizer.sanitize(req.kbId() == null ? "" : req.kbId());
        String authorizedKbId;
        if (!kbId.isEmpty()) {
            authorizedKbId = kbId;
        } else {
            // updates 非空（@NotEmpty 已保证）：取首条 knowledge 推导授权 KB（单键确定性一致）
            String firstKnowledgeId = req.updates().keySet().iterator().next();
            var k = guards.resolveKnowledgeHandlerLevel(LogSanitizer.sanitize(firstKnowledgeId), true);
            authorizedKbId = IdCodec.format(k.getKnowledgeBaseId());
        }
        guards.batchAccessChecks(authorizedKbId);
        tagBatchService.updateTagBatch(authorizedKbId, req.updates());
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    // ── 批量删除 / 重析 ──────────────────────────────────────────────────

    /** 批量删除（异步受理 → 202）。守卫链：dedupe/maxBatch → KB 访问+ownership → 行校验（含搬移中拒绝）。 */
    @PostMapping("/knowledge/batch-delete")
    public ResponseEntity<BatchTaskRespVo> batchDeleteKnowledge(
            @Valid @NonNullBody @RequestBody BatchDeleteRequest req) {
        String kbId = LogSanitizer.sanitize(req.kbId());
        if (req.ids() == null) {
            throw new BizException(AppError.of(FrameworkCode.VALIDATION, 400)
                    .withDetails(LocalizedText.of(KnowledgeCode.DETAIL_FIELD_REQUIRED, "ids")));
        }
        List<String> ids = guards.requireBatchIds(req.ids(), "ids");
        guards.batchAccessChecks(kbId);
        var rows = documentQuery.getKnowledgeBatch(KnowledgeRouteGuards.tenantId(), parseIds(ids));
        if (rows.size() != ids.size()) {
            throw BizException.of(KnowledgeCode.ENTRIES_NOT_FOUND, 400);
        }
        for (var k : rows) {
            guards.rejectMoving(k);
            if (!IdCodec.format(k.getKnowledgeBaseId()).equals(kbId)) {
                throw BizException.of(KnowledgeCode.ENTRY_OUTSIDE_KB, 400,
                        IdCodec.format(k.getId()), kbId);
            }
        }
        String taskId = batchOpsService.batchDeleteKnowledge(kbId, ids);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new BatchTaskRespVo(ids.size(), taskId));
    }

    /**
     * 一切绑定失败（空体/缺字段/畸形 JSON/空数组）都落固定文案——兜底文案优先于
     * 标准绑定细节，故此处保留手动绑定。
     */
    @PostMapping("/knowledge/batch-reparse")
    public ResponseEntity<ReparseTaskDataRespVo> batchReparseKnowledge(
            @RequestBody(required = false) BatchReparseRequest request) {
        BatchReparseRequest parsed = requireBatchReparse(request);
        String kbId = LogSanitizer.sanitize(parsed.kbId());
        List<String> ids = parsed.ids();
        guards.batchAccessChecks(kbId);
        var rows = documentQuery.getKnowledgeBatch(KnowledgeRouteGuards.tenantId(), parseIds(ids));
        if (rows.size() != ids.size()) {
            throw BizException.of(KnowledgeCode.REPARSE_ENTRIES_NOT_FOUND, 400);
        }
        for (var k : rows) {
            guards.rejectMoving(k);
            if (!IdCodec.format(k.getKnowledgeBaseId()).equals(kbId)) {
                throw BizException.of(KnowledgeCode.ENTRY_OUTSIDE_KB, 400,
                        IdCodec.format(k.getId()), kbId);
            }
        }
        String taskId = batchOpsService.batchReparseKnowledge(kbId, ids);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new ReparseTaskDataRespVo(ids.size(), taskId));
    }

    /**
     * 校验批量重解析请求：空体 / 缺 kbId / 缺 ids → 固定文案；ids 去重后为空 → 专属文案；
     * 单批上限 200。
     */
    private static BatchReparseRequest requireBatchReparse(
            BatchReparseRequest request) {
        if (request == null || request.kbId() == null || request.kbId().isBlank()
                || request.ids() == null) {
            throw BizException.of(KnowledgeCode.REPARSE_PARAMS_INVALID, 400);
        }
        List<String> ids = KnowledgeRouteGuards.dedupeIds(request.ids());
        if (ids.isEmpty()) {
            throw BizException.of(KnowledgeCode.REPARSE_IDS_EMPTY, 400);
        }
        if (ids.size() > 200) {
            throw BizException.of(KnowledgeCode.BATCH_TOO_MANY_IDS, 400);
        }
        return new BatchReparseRequest(request.kbId(), ids);
    }

    // ── 文件夹 ───────────────────────────────────────────────────────────

    /** 跨库移动到文件夹（目的地不存在即创建）。 */
    @PostMapping("/knowledge/folder")
    public ResponseEntity<FolderMoveRespVo> moveKnowledgeToFolder(
            @Valid @NonNullBody @RequestBody MoveToFolderRequest req) {
        List<String> ids = guards.requireBatchIds(req.knowledgeIds(), "knowledge_ids");
        String folderPath = req.folderPath() == null ? "" : req.folderPath();
        String kbId = guards.batchAccessChecks(LogSanitizer.sanitize(req.kbId()));
        guards.requireKnowledgeInKb(kbId, ids);
        long affected = folderService.moveKnowledgeToFolder(kbId, ids, folderPath);
        return ResponseEntity.ok(new FolderMoveRespVo(
                KnowledgePaths.normalizeKnowledgeFolderPath(folderPath), affected));
    }

    /** 路由 ownership（纯字符串，KB 缺失放行）→ KB 访问 + ownership（信封）→ service。 */
    @PutMapping("/knowledge-bases/{id}/knowledge/folders")
    public ResponseEntity<FolderMoveRespVo> renameKnowledgeFolder(
            @PathVariable("id") String id,
            @Valid @NonNullBody @RequestBody RenameFolderRequest req) {
        String kbId = LogSanitizer.sanitize(id);
        var routeKb = documentQuery.findKb(IdCodec.required(kbId, "knowledge_base_id"));
        if (routeKb != null) {
            guards.requireOwnedKb(routeKb);
        }
        guards.batchAccessChecks(kbId);
        long affected = folderService.renameKnowledgeFolder(kbId, req.from(), req.to());
        return ResponseEntity.ok(new FolderMoveRespVo(
                KnowledgePaths.normalizeKnowledgeFolderPath(req.to()), affected));
    }

    // ── 跨 KB 搬移 ───────────────────────────────────────────────────────

    /** 源/目标双库守卫链 + 兼容性校验 + 逐行归属/状态校验后入队。 */
    @PostMapping("/knowledge/move")
    public ResponseEntity<MoveKnowledgeRespVo> moveKnowledge(
            @Valid @NonNullBody @RequestBody MoveKnowledgeRequest req) {
        String sourceKbId = LogSanitizer.sanitize(req.sourceKbId());
        String targetKbId = LogSanitizer.sanitize(req.targetKbId());
        String mode = req.mode();
        if (sourceKbId.equals(targetKbId)) {
            throw BizException.of(KnowledgeCode.MOVE_SAME_KB, 400);
        }
        long callerTenant = KnowledgeRouteGuards.tenantId();
        if (callerTenant == 0) {
            throw BizException.of(FrameworkCode.UNAUTHORIZED, 401);
        }
        TenantAPIKeyScope.authorizeKnowledgeBases(
                List.of(sourceKbId, targetKbId));
        // 源库：存在性（404 大写 S）→ 租户（403）→ ownership（信封）；目标库同链
        var sourceKb = documentQuery.findKb(IdCodec.required(sourceKbId, "source_kb_id"));
        if (sourceKb == null) {
            throw BizException.of(KnowledgeCode.SOURCE_KB_NOT_FOUND, 404);
        }
        if (sourceKb.getTenantId() == null || sourceKb.getTenantId() != callerTenant) {
            throw BizException.of(KnowledgeCode.SOURCE_KB_ACCESS_DENIED, 403);
        }
        guards.batchAccessChecks(IdCodec.format(sourceKb.getId()));
        var targetKb = documentQuery.findKb(IdCodec.required(targetKbId, "target_kb_id"));
        if (targetKb == null) {
            throw BizException.of(KnowledgeCode.TARGET_KB_NOT_FOUND, 404);
        }
        if (targetKb.getTenantId() == null || targetKb.getTenantId() != callerTenant) {
            throw BizException.of(KnowledgeCode.TARGET_KB_ACCESS_DENIED, 403);
        }
        guards.batchAccessChecks(IdCodec.format(targetKb.getId()));
        KnowledgeCloneService.validateKBTransferCompatibility(sourceKb, targetKb, mode);
        // dedupe + 空白拒绝 + 归属/状态校验（两句话前后依赖，不能合并）
        Set<String> seen = new LinkedHashSet<>();
        for (String id : req.knowledgeIds()) {
            if (id.trim().isEmpty()) {
                throw BizException.of(KnowledgeCode.KNOWLEDGE_ID_REQUIRED, 400);
            }
            seen.add(id);
        }
        List<String> uniqueIds = new ArrayList<>(seen);
        for (String kId : uniqueIds) {
            var k = documentQuery.getKnowledgeInTenant(callerTenant,
                    IdCodec.required(kId, "knowledge_id"));
            if (k == null) {
                throw BizException.of(KnowledgeCode.MOVE_ITEM_NOT_FOUND, 400, kId);
            }
            if (!sourceKbId.equals(IdCodec.format(k.getKnowledgeBaseId()))) {
                throw BizException.of(KnowledgeCode.MOVE_ITEM_OUTSIDE_SOURCE, 400, kId);
            }
            if (!KnowledgeParseStatus.PARSE_COMPLETED.equals(k.getParseStatus())) {
                throw BizException.of(KnowledgeCode.MOVE_ITEM_NOT_COMPLETED, 400,
                        kId, k.getParseStatus());
            }
        }
        String taskId = KnowledgeTaskIdCodec.generateTaskId("kg_move", callerTenant, sourceKbId);
        moveService.startKnowledgeMove(callerTenant, taskId, uniqueIds, sourceKbId, targetKbId, mode);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new MoveKnowledgeRespVo(
                taskId, sourceKbId, targetKbId, uniqueIds.size()));
    }

    @GetMapping("/knowledge/move/progress/{taskId}")
    public ResponseEntity<KnowledgeMoveProgressRespVo> getKnowledgeMoveProgress(
            @PathVariable("taskId") String taskId) {
        if (taskId == null || taskId.isEmpty()) {
            throw BizException.of(KnowledgeCode.TASK_ID_REQUIRED, 400);
        }
        guards.requireTaskProgressTenant(taskId);
        var progress = moveService.getKnowledgeMoveProgress(taskId);
        if (progress == null) {
            throw BizException.of(KnowledgeCode.MOVE_TASK_NOT_FOUND, 404);
        }
        return ResponseEntity.ok(KnowledgeAssembler.INSTANCE.toVo(progress));
    }

    private static List<Long> parseIds(List<String> ids) {
        return ids == null ? List.of() : ids.stream()
                .map(id -> IdCodec.required(id, "knowledge_id"))
                .toList();
    }
}
