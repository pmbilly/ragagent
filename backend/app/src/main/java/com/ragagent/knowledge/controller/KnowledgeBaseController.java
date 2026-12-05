package com.ragagent.knowledge.controller;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.error.LocalizedText;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.APIKeyScopeContext;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.api.kb.KnowledgeBaseResponse;
import com.ragagent.knowledge.assembler.KnowledgeAssembler;
import com.ragagent.knowledge.controller.vo.CopyKnowledgeBaseRespVo;
import com.ragagent.knowledge.controller.vo.DuplicateKnowledgeBaseRespVo;
import com.ragagent.knowledge.controller.vo.KbCloneProgressRespVo;
import com.ragagent.knowledge.controller.vo.RebuildIndexRespVo;
import com.ragagent.knowledge.dto.HybridSearchRequest;
import com.ragagent.knowledge.dto.kb.CopyKnowledgeBaseRequest;
import com.ragagent.knowledge.dto.kb.CreateKnowledgeBaseRequest;
import com.ragagent.knowledge.dto.kb.KBCloneProgress;
import com.ragagent.knowledge.dto.kb.UpdateKnowledgeBaseRequest;
import com.ragagent.knowledge.service.access.KnowledgeAccessGuard;
import com.ragagent.knowledge.service.base.KnowledgeBaseCommandService;
import com.ragagent.knowledge.service.base.KnowledgeBaseQueryService;
import com.ragagent.knowledge.service.base.KnowledgeBaseRowViews;
import com.ragagent.knowledge.service.dispatch.KnowledgeTaskIdCodec;
import com.ragagent.knowledge.service.management.KnowledgeBatchOpsService;
import com.ragagent.knowledge.service.management.KnowledgeCloneService;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.retrieval.api.HybridSearchPort;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.storage.support.PublicModeForbiddenException;
import com.ragagent.storage.support.ResourceModeException;
import com.ragagent.storage.support.ResourceUrlMode;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库 CRUD 与检索入口：列表/详情/更新/删除、置顶、移动目标、混合检索
 * （POST+GET 双路由）、复制/副本/重建索引与复制进度。
 *
 * <p><b>守卫顺序</b>（契约样例依赖，不能重排）：hybrid-search/duplicate 的路由带
 * KBAccessRead（{@code guard.requireKbAccess}）；copy 的源/目标在 body，handler 内
 * {@code kbQueryService.resolveAccess}——跨租户 403 文案与 move 的 handler 检查刻意不同。</p>
 *
 * <p><b>响应契约</b>（见 {@code docs/knowledge-api-contract-v1.md}）：知识库对象统一由
 * {@link KnowledgeBaseResponse} 输出（camelCase、可空字段显式 null、内部字段不下发）；
 * 成功响应不再包 {@code {data, success}} 信封——单资源直接返回对象、列表直接返回数组，
 * 删除返回 204。</p>
 *
 * <p>create 的 {@code CreateKnowledgeBaseRequest} 兼容 {@code storage_config} 形状
 * （对象存储配置仍由知识库实体的 jsonb 列承载）。</p>
 */
@RestController
@ApiResult
@RequestMapping("/api/admin/v1/knowledge-bases")
@Tag(name = "Knowledge")
public class KnowledgeBaseController {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseController.class);

    private final KnowledgeBaseQueryService kbQueryService;
    private final KnowledgeBaseCommandService kbCommandService;
    private final KnowledgeCloneService cloneService;
    private final KnowledgeBatchOpsService batchOpsService;
    private final KnowledgeAccessGuard guard;
    private final HybridSearchPort hybridSearchService;

    public KnowledgeBaseController(KnowledgeBaseQueryService kbQueryService,
                                   KnowledgeBaseCommandService kbCommandService,
                                   KnowledgeCloneService cloneService,
                                   KnowledgeBatchOpsService batchOpsService,
                                   KnowledgeAccessGuard guard,
                                   HybridSearchPort hybridSearchService) {
        this.kbQueryService = kbQueryService;
        this.kbCommandService = kbCommandService;
        this.cloneService = cloneService;
        this.batchOpsService = batchOpsService;
        this.guard = guard;
        this.hybridSearchService = hybridSearchService;
    }

    /** 创建知识库：请求体字段全部可选（缺省由服务层默认值链补齐）。 */
    @PostMapping
    public ResponseEntity<KnowledgeBaseResponse> createKnowledgeBase(
            @RequestBody(required = false) CreateKnowledgeBaseRequest request) {
        log.info("Start creating knowledge base");
        var kb = kbCommandService.createKnowledgeBase(
                request == null ? CreateKnowledgeBaseRequest.empty().toEntity() : request.toEntity());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(KnowledgeBaseResponse.from(KnowledgeBaseRowViews.rowView(kb), kbQueryService.retrieveDriver()));
    }

    /** 列表；KB 受限的 API Key 只看得到白名单内的库（数据面收口）。 */
    @GetMapping
    public ResponseEntity<List<KnowledgeBaseResponse>> listKnowledgeBases(
            @RequestParam(value = "creator", required = false) String creator) {
        log.info("Start listing knowledge bases");
        var kbs = kbQueryService.listKnowledgeBases(creator);
        var scope = APIKeyScopeContext.current();
        if (scope != null && scope.isKnowledgeBaseRestricted()) {
            kbs = kbs.stream().filter(kb -> scope.allowsKnowledgeBase(IdCodec.format(kb.getId()))).toList();
        }
        String driver = kbQueryService.retrieveDriver();
        return ResponseEntity.ok(kbs.stream().map(kb -> KnowledgeBaseResponse.from(KnowledgeBaseRowViews.rowView(kb), driver)).toList());
    }

    @GetMapping("/{id}")
    public ResponseEntity<KnowledgeBaseResponse> getKnowledgeBase(@PathVariable("id") String id) {
        log.info("Start retrieving knowledge base, ID: {}", id);
        var kb = kbQueryService.getKnowledgeBase(IdCodec.required(id, "knowledge_base_id"));
        return ResponseEntity.ok(KnowledgeBaseResponse.from(KnowledgeBaseRowViews.rowView(kb), kbQueryService.retrieveDriver()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<KnowledgeBaseResponse> updateKnowledgeBase(
            @PathVariable("id") String id,
            @Valid @NonNullBody @RequestBody UpdateKnowledgeBaseRequest req) {
        log.info("Start updating knowledge base, ID: {}", id);
        var existing = kbQueryService.getKnowledgeBase(IdCodec.required(id, "knowledge_base_id"));
        kbQueryService.checkOwnership(existing.getId());
        if (req.name() != null && req.name().isEmpty()) {
            throw new BizException(AppError.of(FrameworkCode.VALIDATION, 400)
                    .withDetails(LocalizedText.of(KnowledgeCode.DETAIL_FIELD_REQUIRED, "name")));
        }
        existing = kbCommandService.updateKnowledgeBase(existing, req.name(), req.description(), req.config());
        return ResponseEntity.ok(KnowledgeBaseResponse.from(KnowledgeBaseRowViews.rowView(existing), kbQueryService.retrieveDriver()));
    }

    /** 删除知识库；成功返回 204（无响应体，见契约文档）。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteKnowledgeBase(@PathVariable("id") String id) {
        log.info("Start deleting knowledge base, ID: {}", id);
        var existing = kbQueryService.getKnowledgeBase(IdCodec.required(id, "knowledge_base_id"));
        kbQueryService.checkOwnership(existing.getId());
        if (!TenantRole.fromString(TenantContext.currentRole()).hasPermission(TenantRole.ADMIN)) {
            throw BizException.of(KnowledgeCode.KB_DELETE_FORBIDDEN, 403);
        }
        kbCommandService.deleteKnowledgeBase(id);
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    @PutMapping("/{id}/pin")
    public ResponseEntity<KnowledgeBaseResponse> togglePin(@PathVariable("id") String id) {
        log.info("Start toggling pin for knowledge base, ID: {}", id);
        var kb = kbCommandService.togglePin(id);
        return ResponseEntity.ok(KnowledgeBaseResponse.from(KnowledgeBaseRowViews.rowView(kb), kbQueryService.retrieveDriver()));
    }

    @GetMapping("/{id}/move-targets")
    public ResponseEntity<List<KnowledgeBaseResponse>> listMoveTargets(@PathVariable("id") String id) {
        log.info("Start listing move targets, ID: {}", id);
        var targets = kbQueryService.listMoveTargets(IdCodec.required(id, "knowledge_base_id"));
        String driver = kbQueryService.retrieveDriver();
        return ResponseEntity.ok(targets.stream().map(kb -> KnowledgeBaseResponse.from(KnowledgeBaseRowViews.rowView(kb), driver)).toList());
    }

    // ── hybrid-search / copy / duplicate / rebuild-index / copy progress ──

    /** POST 与 GET 双路由同一 handler（GET 带 JSON body 兼容 #1727）。 */
    @PostMapping("/{id}/hybrid-search")
    public ResponseEntity<List<SearchResult>> hybridSearchPost(
            @PathVariable("id") String id,
            @Valid @NonNullBody @RequestBody HybridSearchRequest req,
            @RequestParam(value = "resourceUrls", required = false) String resourceUrls) {
        return hybridSearch(id, req, resourceUrls);
    }

    @GetMapping("/{id}/hybrid-search")
    public ResponseEntity<List<SearchResult>> hybridSearchGet(
            @PathVariable("id") String id,
            @Valid @NonNullBody @RequestBody HybridSearchRequest req,
            @RequestParam(value = "resourceUrls", required = false) String resourceUrls) {
        return hybridSearch(id, req, resourceUrls);
    }

    private ResponseEntity<List<SearchResult>> hybridSearch(String id, HybridSearchRequest req,
            String resourceUrls) {
        log.info("Start hybrid search");
        var kb = guard.requireKbAccess(id);
        boolean precomputedVectorOnly = req.queryEmbedding() != null
                && req.queryEmbedding().length > 0
                && Boolean.TRUE.equals(req.disableKeywordsMatch())
                && !Boolean.TRUE.equals(req.disableVectorMatch());
        if ((req.queryText() == null || req.queryText().trim().isEmpty()) && !precomputedVectorOnly) {
            throw BizException.of(KnowledgeCode.SEARCH_QUERY_REQUIRED, 400);
        }
        // resource_urls：public 拒绝 → 403；其他坏值 → 400
        try {
            ResourceUrlMode.resolve(resourceUrls);
        } catch (PublicModeForbiddenException e) {
            log.warn("Rejected resource URL mode", e);
            throw BizException.of(KnowledgeCode.RESOURCE_URL_MODE_FORBIDDEN, 403);
        } catch (ResourceModeException e) {
            log.warn("Rejected resource URL mode", e);
            throw BizException.of(KnowledgeCode.RESOURCE_URL_MODE_INVALID, 400,
                    resourceUrls == null ? "" : resourceUrls);
        }
        // 多库 scope：knowledge_base_ids 优先，缺省单库；API-Key 白名单 + 租户归属校验
        List<String> searchKbIds = req.knowledgeBaseIds() != null && !req.knowledgeBaseIds().isEmpty()
                ? new ArrayList<>(req.knowledgeBaseIds())
                : List.of(IdCodec.format(kb.getId()));
        TenantAPIKeyScope.authorizeKnowledgeBases(searchKbIds);
        kbQueryService.validatedSearchKbIds(IdCodec.format(kb.getId()), req.knowledgeBaseIds());

        // 检索执行：pgvector + PGroonga + RRF + FAQ 后处理 + 富化装配
        SearchParams params = new SearchParams();
        params.setQueryText(req.queryText() == null ? "" : req.queryText());
        if (req.queryEmbedding() != null && req.queryEmbedding().length > 0) {
            params.setQueryEmbedding(req.queryEmbedding());
        }
        params.setVectorThreshold(req.vectorThreshold() == null ? 0.0 : req.vectorThreshold());
        params.setKeywordThreshold(req.keywordThreshold() == null ? 0.0 : req.keywordThreshold());
        params.setMatchCount(req.matchCount() == null ? 0 : req.matchCount());
        params.setDisableKeywordsMatch(Boolean.TRUE.equals(req.disableKeywordsMatch()));
        params.setDisableVectorMatch(Boolean.TRUE.equals(req.disableVectorMatch()));
        params.setSkipContextEnrichment(Boolean.TRUE.equals(req.skipContextEnrichment()));
        params.setKnowledgeIds(req.knowledgeIds() == null ? List.of() : req.knowledgeIds());
        params.setTagIds(req.tagIds() == null ? List.of() : req.tagIds());
        params.setKnowledgeBaseIds(searchKbIds);
        List<SearchResult> results =
                hybridSearchService.hybridSearch(IdCodec.format(kb.getId()), params);
        // 空结果归一为空数组（裸列表契约：不返回空体，也不用 null 表示空）
        return ResponseEntity.ok(results == null ? List.of() : results);
    }

    /** 复制知识库（源在 body）；targetId 缺省 = 创建新库。异步受理 → 202 + 任务信息。 */
    @PostMapping("/copy")
    public ResponseEntity<CopyKnowledgeBaseRespVo> copyKnowledgeBase(
            @Valid @NonNullBody @RequestBody CopyKnowledgeBaseRequest req) {
        log.info("Start copying knowledge base");
        String sourceId = req.sourceId() == null ? "" : req.sourceId();
        String targetId = req.targetId() == null ? "" : req.targetId();
        long sourceIdValue = IdCodec.required(sourceId, "source_id");
        String explicitTaskId = req.taskId() == null ? "" : req.taskId();
        long caller = TenantContext.currentTenantId() == null ? 0 : TenantContext.currentTenantId();
        if (caller == 0) {
            throw BizException.of(FrameworkCode.UNAUTHORIZED, 401);
        }
        var source = kbQueryService.resolveAccess(sourceId);
        if (source.tenantId() == null || source.tenantId() != caller) {
            throw BizException.of(KnowledgeCode.KB_COPY_SOURCE_FORBIDDEN, 403);
        }
        String taskId = explicitTaskId;
        if (taskId.isEmpty()) {
            taskId = KnowledgeTaskIdCodec.generateTaskId("kb_clone", caller, sourceId);
        } else {
            requireTaskProgressTenant(taskId);
        }
        boolean create = targetId.isEmpty();
        String reservedTargetId;
        String creatorId = "";
        if (create) {
            String uid = TenantContext.currentUserId();
            if (uid != null && !uid.startsWith("system-")) {
                creatorId = uid;
            }
            long newId = IdWorker.getId();
            reservedTargetId = IdCodec.format(newId);
            kbCommandService.newTarget(newId, caller,
                    IdCodec.optional(creatorId, "creator_id"));
        } else {
            var existing = kbQueryService.resolveAccess(targetId);
            if (existing.tenantId() == null || existing.tenantId() != caller) {
                throw BizException.of(KnowledgeCode.KB_COPY_TARGET_FORBIDDEN, 403);
            }
            String role = TenantContext.currentRole();
            boolean admin = TenantRole.fromString(role).hasPermission(TenantRole.ADMIN);
            if (!admin && (existing.creatorId() == null || existing.creatorId().isEmpty()
                    || !existing.creatorId().equals(TenantContext.currentUserId()))) {
                throw BizException.of(KnowledgeCode.KB_REPLACE_FORBIDDEN, 403);
            }
            kbQueryService.validateCloneCompatibilityByIds(sourceIdValue,
                    IdCodec.required(targetId, "target_id"));
            reservedTargetId = targetId;
        }
        cloneService.startKBClone(caller, taskId, sourceId, reservedTargetId, create, creatorId);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new CopyKnowledgeBaseRespVo(taskId, sourceId, reservedTargetId));
    }

    /** 复制进度（前端轮询直到 {@code terminal}）。 */
    @GetMapping("/copy/progress/{taskId}")
    public ResponseEntity<KbCloneProgressRespVo> getKBCloneProgress(@PathVariable("taskId") String taskId) {
        if (taskId == null || taskId.isEmpty()) {
            throw BizException.of(KnowledgeCode.TASK_ID_REQUIRED, 400);
        }
        requireTaskProgressTenant(taskId);
        KBCloneProgress progress = cloneService.getKBCloneProgress(taskId);
        if (progress == null) {
            throw BizException.of(KnowledgeCode.CLONE_TASK_NOT_FOUND, 404);
        }
        return ResponseEntity.ok(KnowledgeAssembler.INSTANCE.toVo(progress));
    }

    /** 任务租户必须与调用方一致，否则 404（不泄露他租户任务存在性）。 */
    private void requireTaskProgressTenant(String taskId) {
        Long taskTenant = KnowledgeTaskIdCodec.taskTenantId(taskId);
        if (taskTenant == null) {
            throw BizException.of(KnowledgeCode.TASK_ID_INVALID, 400);
        }
        Long caller = TenantContext.currentTenantId();
        if (caller == null || caller == 0) {
            throw BizException.of(FrameworkCode.UNAUTHORIZED, 401);
        }
        if (!taskTenant.equals(caller)) {
            throw BizException.of(KnowledgeCode.TASK_NOT_FOUND, 404);
        }
    }

    /** 索引策略变更后对 KB 内全部知识重跑处理管线（裸返回重建条数）。 */
    @PostMapping("/{id}/rebuild-index")
    public ResponseEntity<RebuildIndexRespVo> rebuildIndex(@PathVariable("id") String id) {
        log.info("Start rebuilding knowledge base index, ID: {}", id);
        String kbId = id == null ? "" : id;
        if (kbId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KB_ID_REQUIRED, 400);
        }
        guard.requireKbAccess(kbId);
        long callerTenant = TenantContext.currentTenantId() == null ? 0 : TenantContext.currentTenantId();
        var sourceKb = kbQueryService.getAllTenantById(IdCodec.required(kbId, "knowledge_base_id"));
        if (sourceKb == null) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        if (sourceKb.getTenantId() == null || sourceKb.getTenantId() != callerTenant) {
            log.warn("Knowledge base rebuild rejected: belongs to another tenant");
            throw BizException.of(KnowledgeCode.KB_REBUILD_FORBIDDEN, 403);
        }
        int count = batchOpsService.rebuildKnowledgeBaseIndex(kbId);
        return ResponseEntity.ok(new RebuildIndexRespVo(count));
    }

    /** 同步克隆设置（名字带 " 副本"，重名去重）。 */
    @PostMapping("/{id}/duplicate")
    public ResponseEntity<DuplicateKnowledgeBaseRespVo> duplicateKnowledgeBase(@PathVariable("id") String id) {
        log.info("Start duplicating knowledge base, ID: {}", id);
        String sourceId = id == null ? "" : id;
        if (sourceId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KB_ID_REQUIRED, 400);
        }
        guard.requireKbAccess(sourceId);
        long callerTenant = TenantContext.currentTenantId() == null ? 0 : TenantContext.currentTenantId();
        var sourceKb = kbQueryService.getAllTenantById(IdCodec.required(sourceId, "knowledge_base_id"));
        if (sourceKb == null) {
            // 路由守卫已兜住缺失；此分支保留 handler 的 NotFound 文案
            throw BizException.of(KnowledgeCode.SOURCE_KB_NOT_FOUND, 404);
        }
        if (sourceKb.getTenantId() == null || sourceKb.getTenantId() != callerTenant) {
            log.warn("Knowledge base duplicate rejected: source belongs to another tenant");
            throw BizException.of(KnowledgeCode.KB_DUPLICATE_FORBIDDEN, 403);
        }
        var targetKb = cloneService.duplicateKnowledgeBase(sourceId);
        return ResponseEntity.status(HttpStatus.CREATED).body(new DuplicateKnowledgeBaseRespVo(
                sourceId, IdCodec.format(targetKb.getId()),
                KnowledgeBaseResponse.from(KnowledgeBaseRowViews.rowView(targetKb), kbQueryService.retrieveDriver())));
    }
}
