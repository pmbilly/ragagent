package com.ragagent.knowledge.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.DynamicJsonBody;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.assembler.KnowledgeAssembler;
import com.ragagent.knowledge.controller.vo.KnowledgeRespVo;
import com.ragagent.knowledge.dto.doc.KnowledgeResponse;
import com.ragagent.knowledge.dto.doc.ReparseKnowledgeRequest;
import com.ragagent.knowledge.service.access.KnowledgeRouteGuards;
import com.ragagent.knowledge.service.document.DocumentQueryService;
import com.ragagent.knowledge.service.enrichment.KnowledgeSummaryService;
import com.ragagent.knowledge.service.management.KnowledgeParseService;
import com.ragagent.knowledge.service.query.KnowledgeSpanService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识文档处理面：解析进度 span、摘要重建、重新解析与取消解析。
 * 守卫链与 {@link KnowledgeController} 相同（见 {@link KnowledgeRouteGuards}）。
 */
@RestController
@ApiResult
@RequestMapping("/api/admin/v1")
@Tag(name = "Knowledge")
public class KnowledgeProcessController {

    private final DocumentQueryService documentQuery;
    private final KnowledgeSpanService spanService;
    private final KnowledgeSummaryService summaryService;
    private final KnowledgeParseService parseService;
    private final KnowledgeRouteGuards guards;

    public KnowledgeProcessController(DocumentQueryService documentQuery,
                                      KnowledgeSpanService spanService,
                                      KnowledgeSummaryService summaryService,
                                      KnowledgeParseService parseService,
                                      KnowledgeRouteGuards guards) {
        this.documentQuery = documentQuery;
        this.spanService = spanService;
        this.summaryService = summaryService;
        this.parseService = parseService;
        this.guards = guards;
    }

    /** {@code /stages} 与 {@code /spans} 两个路径同 handler（不透明 JSON 载荷）。 */
    @GetMapping({"/knowledge/{id}/stages", "/knowledge/{id}/spans"})
    public ResponseEntity<DynamicJsonBody> getKnowledgeSpans(
            @PathVariable("id") String id,
            @RequestParam(value = "attempt", required = false) String attempt) {
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, false);
        var knowledge = documentQuery.getKnowledge(IdCodec.required(safeId, "knowledge_id"));
        int requestedAttempt = 0;
        if (attempt != null && !attempt.trim().isEmpty()) {
            try {
                int n = Integer.parseInt(attempt.trim());
                if (n > 0) {
                    requestedAttempt = n;
                }
            } catch (NumberFormatException ignored) {
                // 非法 attempt 保持 0（取最新）
            }
        }
        return ResponseEntity.ok(DynamicJsonBody.of(spanService.knowledgeSpans(knowledge, requestedAttempt)));
    }

    /** 无既有摘要 → 同步重生；有 → 入队刷新并回读 pending 态。 */
    @PostMapping("/knowledge/{id}/regenerate-summary")
    public ResponseEntity<KnowledgeRespVo> regenerateKnowledgeSummary(
            @PathVariable("id") String id) {
        String safeId = requireKnowledgeId(id);
        var knowledge = guards.resolveKnowledgeByGuard(safeId, true);
        var result = knowledge.getSummaryStatus() == null || knowledge.getSummaryStatus().isEmpty()
                || "none".equals(knowledge.getSummaryStatus())
                ? KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(summaryService.regenerateKnowledgeSummary(safeId)))
                : refreshAndReload(safeId);
        return ResponseEntity.ok(result);
    }

    /**
     * 重新解析（异步受理）：返回受理后的文档视图，前端凭 {@code parseStatus} 跟进。
     *
     * <p>body 可整体省略（保留上传时的 {@code metadata.processOverrides}）；带
     * {@code processConfig} 时用它**替换**既有覆盖——重解析弹窗里的选择必须生效。</p>
     */
    @PostMapping("/knowledge/{id}/reparse")
    public ResponseEntity<KnowledgeRespVo> reparseKnowledge(
            @PathVariable("id") String id,
            @RequestBody(required = false) ReparseKnowledgeRequest request) {
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, true);
        JsonNode processConfig = request == null ? null : request.processConfig();
        var k = parseService.reparseKnowledge(safeId, processConfig);
        return ResponseEntity.ok(KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(k)));
    }

    /** 取消进行中的解析（异步受理）。 */
    @PostMapping("/knowledge/{id}/cancel-parse")
    public ResponseEntity<KnowledgeRespVo> cancelKnowledgeParse(
            @PathVariable("id") String id) {
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, true);
        var k = parseService.cancelKnowledgeParse(safeId);
        return ResponseEntity.ok(KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(k)));
    }

    private KnowledgeRespVo refreshAndReload(String safeId) {
        summaryService.requestKnowledgeSummaryRefresh(safeId);
        return KnowledgeAssembler.INSTANCE.toVo(KnowledgeResponse.from(
                documentQuery.getKnowledge(IdCodec.required(safeId, "knowledge_id"))));
    }

    private String requireKnowledgeId(String id) {
        String safeId = LogSanitizer.sanitize(id);
        if (safeId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_ID_REQUIRED, 400);
        }
        return safeId;
    }
}
