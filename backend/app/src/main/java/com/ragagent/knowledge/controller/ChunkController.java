package com.ragagent.knowledge.controller;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.DomainCode;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.error.LocalizedText;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.RejectEmptyBody;
import com.ragagent.knowledge.api.GeneratedQuestion;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.assembler.ChunkAssembler;
import com.ragagent.knowledge.controller.vo.ChunkRespVo;
import com.ragagent.knowledge.controller.vo.ChunkRevisionRespVo;
import com.ragagent.knowledge.controller.vo.ChunkUpdateRespVo;
import com.ragagent.knowledge.controller.vo.GeneratedQuestionRespVo;
import com.ragagent.knowledge.dto.chunk.ChunkResponse;
import com.ragagent.knowledge.dto.chunk.ChunkRevisionResponse;
import com.ragagent.knowledge.dto.chunk.RevertChunkRequest;
import com.ragagent.knowledge.dto.chunk.UpdateChunkRequest;
import com.ragagent.knowledge.dto.faq.DeleteGeneratedQuestionRequest;
import com.ragagent.knowledge.dto.faq.GeneratedQuestionResponse;
import com.ragagent.knowledge.dto.faq.UpsertGeneratedQuestionRequest;
import com.ragagent.knowledge.service.access.ChunkAccessGuard;
import com.ragagent.knowledge.service.chunk.ChunkEditService;
import com.ragagent.knowledge.service.chunk.ChunkQuestionService;
import com.ragagent.knowledge.service.chunk.ChunkReadService;
import com.ragagent.knowledge.support.ChunkNotFoundException;
import com.ragagent.knowledge.support.ChunkRevisionConflictException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * chunk 路由：编辑/生成问题两服务与仓储读面的 HTTP 绑定层。
 *
 * <p><b>守卫链</b>：写路径 = ownership → KB 访问 → handler；读路径 = KB 访问 → handler
 * （判定顺序为既有契约，不能重排，详见 {@link ChunkAccessGuard}）。</p>
 *
 * <p><b>错误形态分层</b>（契约样例锁定）：update/delete 的业务失败 → 500；
 * revert 的同类错误 → 400——同一 service 异常在两个端点的 HTTP 形态刻意不同，
 * 异常映射按端点分开写，文案按业务码从资源渲染。</p>
 */
@RestController
@ApiResult
@Tag(name = "Knowledge")
public class ChunkController {

    private static final Logger log = LoggerFactory.getLogger(ChunkController.class);

    private final ChunkEditService chunkEdit;
    private final ChunkQuestionService chunkQuestion;
    private final ChunkReadService chunkRead;
    private final ChunkAccessGuard guard;

    public ChunkController(ChunkEditService chunkEdit,
                           ChunkQuestionService chunkQuestion,
                           ChunkReadService chunkRead,
                           ChunkAccessGuard guard) {
        this.chunkEdit = chunkEdit;
        this.chunkQuestion = chunkQuestion;
        this.chunkRead = chunkRead;
        this.guard = guard;
    }

    // ── 读 ──

    /** 分页钳位：page&lt;1→1、size&lt;1→10、size&gt;100→100（size 的小值是合法值，非 clamp）。 */
    @GetMapping({"/api/admin/v1/knowledge-items/{knowledgeId}/chunks", "/api/open/v1/knowledge-items/{knowledgeId}/chunks"})
    public ResponseEntity<PageResult<ChunkRespVo>> listKnowledgeChunks(
            @PathVariable("knowledgeId") String knowledgeId,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "pageSize", required = false) String pageSize,
            @RequestParam(value = "chunkType", required = false) List<String> chunkType) {
        String kgId = LogSanitizer.sanitize(knowledgeId);
        if (kgId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_ID_REQUIRED, 400);
        }
        int pageValue = bindPagination(page, "page", false);
        if (pageValue < 1) {
            pageValue = 1;
        }
        int sizeValue = bindPagination(pageSize, "pageSize", true);
        if (sizeValue < 1) {
            sizeValue = 10;
        }
        if (sizeValue > 100) {
            sizeValue = 100;
        }

        // 默认只取 text 分块；调用方可用 ?chunkType=image_caption 等覆盖
        List<String> types = (chunkType == null || chunkType.isEmpty())
                ? List.of("text") : chunkType;

        guard.requireKbAccess(guard.kbIdFromKnowledgeParam(kgId));

        ChunkReadService.ChunkPageView result = chunkRead.listPagedChunks(
                tenantId(), kgId, (pageValue - 1) * sizeValue, sizeValue, types);

        List<ChunkRespVo> items = result.items().stream()
                .map(ChunkResponse::from)
                .map(ChunkAssembler::toVo)
                .toList();
        return ResponseEntity.ok(PageResult.of(items, result.total(), pageValue, sizeValue));
    }

    @GetMapping({"/api/admin/v1/chunks/{id}", "/api/open/v1/chunks/{id}"})
    public ResponseEntity<ChunkRespVo> getChunkByIdOnly(@PathVariable("id") String id) {
        String chunkId = LogSanitizer.sanitize(id);
        if (chunkId.isEmpty()) {
            throw BizException.of(KnowledgeCode.CHUNK_ID_REQUIRED, 400);
        }
        guard.requireKbAccess(guard.kbIdFromChunkParam(chunkId));
        try {
            return ResponseEntity.ok(
                    ChunkAssembler.toVo(chunkRead.getChunkResponseByIdOnly(chunkId)));
        } catch (ChunkNotFoundException e) {
            throw BizException.of(KnowledgeCode.CHUNK_NOT_FOUND_READ, 404);
        }
    }

    /** 分块修订历史（直接返回数组）。 */
    @GetMapping("/api/admin/v1/chunks/{id}/revisions")
    public ResponseEntity<List<ChunkRevisionRespVo>> listChunkRevisions(
            @PathVariable("id") String id) {
        String chunkId = fetchChunkAndVerifyOwnershipById(id);
        List<ChunkRevisionRespVo> items = chunkEdit.listChunkRevisions(chunkId).stream()
                .map(ChunkRevisionResponse::from)
                .map(ChunkAssembler::toVo)
                .toList();
        return ResponseEntity.ok(items);
    }

    // ── 更新 / 回滚 ──

    /** 业务失败（fmt.Errorf 族）→ 500 信封 message=原文。 */
    @PutMapping("/api/admin/v1/chunks/{id}")
    public ResponseEntity<ChunkUpdateRespVo> updateChunk(
            @PathVariable("id") String id,
            @Valid @RejectEmptyBody @RequestBody(required = false) UpdateChunkRequest req) {
        String chunkId = fetchChunkAndVerifyOwnershipById(id);
        UpdateChunkRequest body = req == null ? new UpdateChunkRequest(null, null, null) : req;
        try {
            var updated = chunkEdit.updateDocumentChunk(
                    chunkId, body.content(), body.enabled(), body.expectedRevision());
            return updatedResponse(ChunkResponse.from(updated), updated.getKnowledgeId());
        } catch (ChunkRevisionConflictException e) {
            throw BizException.of(KnowledgeCode.CHUNK_REVISION_CONFLICT, 409);
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Chunk update failed", e);
            throw BizException.of(KnowledgeCode.CHUNK_UPDATE_FAILED, 500);
        }
    }

    /** 未归类的运行时异常在这里是 <b>400</b> 不是 500（revert 端点特有）。 */
    @PostMapping("/api/admin/v1/chunks/{id}/revert")
    public ResponseEntity<ChunkUpdateRespVo> revertChunk(
            @PathVariable("id") String id,
            @Valid @RejectEmptyBody @RequestBody(required = false) RevertChunkRequest req) {
        String chunkId = fetchChunkAndVerifyOwnershipById(id);
        RevertChunkRequest body = req == null ? new RevertChunkRequest(null, null) : req;
        if (body.revision() != null && body.revision() < 0) {
            throw BizException.of(KnowledgeCode.CHUNK_REVISION_INVALID, 400);
        }
        try {
            var updated = chunkEdit.revertDocumentChunk(chunkId, body.revision(),
                    body.expectedRevision());
            return updatedResponse(ChunkResponse.from(updated), updated.getKnowledgeId());
        } catch (ChunkRevisionConflictException e) {
            throw BizException.of(KnowledgeCode.CHUNK_REVISION_CONFLICT, 409);
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Chunk revert failed", e);
            throw BizException.of(KnowledgeCode.CHUNK_REVERT_FAILED, 400);
        }
    }

    // ── 生成问题 ──

    @PutMapping("/api/admin/v1/chunks/{id}/questions")
    public ResponseEntity<GeneratedQuestionRespVo> upsertGeneratedQuestion(
            @PathVariable("id") String id,
            @Valid @RequestBody UpsertGeneratedQuestionRequest req) {
        String chunkId = LogSanitizer.sanitize(id);
        if (chunkId.isEmpty()) {
            throw BizException.of(KnowledgeCode.CHUNK_ID_MISSING, 400);
        }
        if (req.question() == null) {
            throw new BizException(AppError.of(FrameworkCode.VALIDATION, 400)
                    .withDetails(LocalizedText.of(KnowledgeCode.DETAIL_FIELD_REQUIRED, "question")));
        }
        guard.requireOwnedChunkKbByChunk(chunkId);
        String questionId = req.questionId() == null ? "" : req.questionId();
        guard.requireKbAccess(guard.kbIdFromChunkParam(chunkId));
        GeneratedQuestion item = chunkQuestion.upsertGeneratedQuestion(
                chunkId, questionId, req.question());
        return ResponseEntity.ok(ChunkAssembler.toVo(GeneratedQuestionResponse.from(item)));
    }

    /** 重新生成问题（直接返回数组）。 */
    @PostMapping("/api/admin/v1/chunks/{id}/questions/regenerate")
    public ResponseEntity<List<GeneratedQuestionRespVo>> regenerateGeneratedQuestions(
            @PathVariable("id") String id) {
        String chunkId = LogSanitizer.sanitize(id);
        if (chunkId.isEmpty()) {
            throw BizException.of(KnowledgeCode.CHUNK_ID_MISSING, 400);
        }
        guard.requireOwnedChunkKbByChunk(chunkId);
        guard.requireKbAccess(guard.kbIdFromChunkParam(chunkId));
        List<GeneratedQuestionRespVo> items = chunkQuestion.regenerateChunkQuestions(chunkId)
                .stream()
                .map(GeneratedQuestionResponse::from)
                .map(ChunkAssembler::toVo)
                .toList();
        return ResponseEntity.ok(items);
    }

    /**
     * 一切 bind 失败（EOF/缺字段/畸形 JSON/null 字面量）都落固定文案
     * 「Question ID is required」——body 可省，缺字段/空体统一走该固定文案。
     */
    @DeleteMapping("/api/admin/v1/chunks/{id}/questions")
    public ApiResponse<Void> deleteGeneratedQuestion(
            @PathVariable("id") String id,
            @RequestBody(required = false) DeleteGeneratedQuestionRequest req) {
        String chunkId = LogSanitizer.sanitize(id);
        if (chunkId.isEmpty()) {
            throw BizException.of(KnowledgeCode.CHUNK_ID_REQUIRED, 400);
        }
        String questionId = req == null || req.questionId() == null ? "" : req.questionId();
        if (questionId.isEmpty()) {
            throw BizException.of(KnowledgeCode.QUESTION_ID_REQUIRED, 400);
        }
        guard.requireOwnedChunkKbByChunk(chunkId);
        guard.requireKbAccess(guard.kbIdFromChunkParam(chunkId));
        chunkQuestion.deleteGeneratedQuestion(chunkId, questionId);
        return ApiResponse.ok();   // 204 退役 ⇒ 200 + 外壳
    }

    // ── 删除 ──

    @DeleteMapping({"/api/admin/v1/chunks/{id}", "/api/open/v1/chunks/{id}"})
    public ApiResponse<Void> deleteChunk(
            @PathVariable("id") String id) {
        String chunkId = fetchChunkAndVerifyOwnershipById(id);
        try {
            chunkEdit.deleteChunk(chunkId);
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Chunk delete failed", e);
            throw BizException.of(KnowledgeCode.CHUNK_DELETE_FAILED, 500);
        }
        return ApiResponse.ok();   // 204 退役 ⇒ 200 + 外壳
    }

    @DeleteMapping("/api/admin/v1/knowledge-items/{knowledgeId}/chunks")
    public ApiResponse<Void> deleteChunksByKnowledgeId(
            @PathVariable("knowledgeId") String knowledgeId) {
        String kgId = LogSanitizer.sanitize(knowledgeId);
        if (kgId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_ID_REQUIRED, 400);
        }
        guard.requireOwnedChunkKbByKnowledge(kgId);
        guard.requireKbAccess(guard.kbIdFromKnowledgeParam(kgId));
        try {
            chunkEdit.deleteChunksByKnowledgeId(kgId);
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Chunk delete-all failed", e);
            throw BizException.of(KnowledgeCode.CHUNK_DELETE_FAILED, 500);
        }
        return ApiResponse.ok();   // 204 退役 ⇒ 200 + 外壳
    }

    // ── 共用 ──

    /** 取 chunk 并校验属于 URL 里的 :knowledge_id（同租户横向越权防线）；守卫链先行。 */
    /**
     * 按 chunk id 校验归属（chunk ID 全局唯一）：先反查 knowledgeId，再走 KB 校验链。
     * 路径不再携带 knowledgeId（rebuild-04：chunk 资源 ID 全局唯一）。
     */
    private String fetchChunkAndVerifyOwnershipById(String id) {
        String chunkId = LogSanitizer.sanitize(id);
        if (chunkId.isEmpty()) {
            throw BizException.of(KnowledgeCode.CHUNK_ID_REQUIRED, 400);
        }
        String knowledgeId;
        try {
            knowledgeId = chunkRead.getChunkById(tenantId(), chunkId).getKnowledgeId();
        } catch (ChunkNotFoundException e) {
            throw BizException.of(KnowledgeCode.CHUNK_NOT_FOUND_READ, 404);
        }
        guard.requireOwnedChunkKbByKnowledge(knowledgeId);
        guard.requireKbAccess(guard.kbIdFromKnowledgeParam(knowledgeId));
        return chunkId;
    }

    private String fetchChunkAndVerifyOwnership(String knowledgeId, String id) {
        String kgId = LogSanitizer.sanitize(knowledgeId);
        if (kgId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_ID_REQUIRED, 400);
        }
        String chunkId = LogSanitizer.sanitize(id);
        if (chunkId.isEmpty()) {
            throw BizException.of(KnowledgeCode.CHUNK_ID_REQUIRED, 400);
        }
        guard.requireOwnedChunkKbByKnowledge(kgId);
        guard.requireKbAccess(guard.kbIdFromKnowledgeParam(kgId));
        String ownedChunkId;
        try {
            ownedChunkId = chunkRead.chunkIdIfOwned(tenantId(), kgId, chunkId);
        } catch (ChunkNotFoundException e) {
            throw BizException.of(KnowledgeCode.CHUNK_NOT_FOUND_READ, 404);
        }
        if (ownedChunkId == null) {
            throw BizException.of(KnowledgeCode.CHUNK_ACCESS_DENIED, 403);
        }
        return ownedChunkId;
    }

    /** 更新/回滚的成功响应；knowledge 摘要重载失败仅 WARN（两键缺席）。 */
    private ResponseEntity<ChunkUpdateRespVo> updatedResponse(
            ChunkResponse response, String knowledgeId) {
        ChunkReadService.SummaryReload knowledge = null;
        try {
            knowledge = chunkRead.findSummaryReloadView(knowledgeId, tenantId());
        } catch (RuntimeException e) {
            log.warn("Chunk updated but failed to reload summary status for {}: {}",
                    LogSanitizer.sanitize(knowledgeId), errText(e));
        }
        if (knowledge == null) {
            return ResponseEntity.ok(new ChunkUpdateRespVo(
                    ChunkAssembler.toVo(response), null, null));
        }
        return ResponseEntity.ok(new ChunkUpdateRespVo(
                ChunkAssembler.toVo(response),
                emptyToNull(knowledge.description()),
                emptyToNull(knowledge.summaryStatus())));
    }

    /**
     * 分页 query 绑定：解析失败 → 400「page: 类型不正确」；&lt;1 →「必须为正整数」；
     * page=0 与缺省同义。message 统一「分页参数不合法」。
     */
    private static int bindPagination(String raw, String field, boolean withMax) {
        if (raw == null || raw.isEmpty()) {
            return 0;
        }
        final long value;
        try {
            value = Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw paginationError(KnowledgeCode.DETAIL_FIELD_TYPE, field);
        }
        if (value == 0) {
            return 0;
        }
        if (value < 1) {
            throw paginationError(KnowledgeCode.DETAIL_FIELD_POSITIVE, field);
        }
        if (withMax && value > 1000) {
            throw paginationError(KnowledgeCode.DETAIL_FIELD_MAX, field, "1000");
        }
        return (int) value;
    }

    private static BizException paginationError(DomainCode detailCode, Object... args) {
        return new BizException(AppError.of(KnowledgeCode.PAGINATION_INVALID, 400)
                .withDetails(LocalizedText.of(detailCode, args)));
    }

    /** BizException 的 message 已是双前缀形态，直接用（500/400 面的 message=原文）。 */
    private static String errText(RuntimeException e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    /** 空串按"未设置"处理（契约：不用空串代替 null）。 */
    private static String emptyToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    private static long tenantId() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0 : tid;
    }
}
