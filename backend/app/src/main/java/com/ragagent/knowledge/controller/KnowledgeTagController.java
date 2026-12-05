package com.ragagent.knowledge.controller;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.error.LocalizedText;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.assembler.KnowledgeAssembler;
import com.ragagent.knowledge.controller.vo.KnowledgeTagRespVo;
import com.ragagent.knowledge.controller.vo.KnowledgeTagWithStatsRespVo;
import com.ragagent.knowledge.dto.tag.CreateTagRequest;
import com.ragagent.knowledge.dto.tag.DeleteTagRequest;
import com.ragagent.knowledge.dto.tag.KnowledgeTagResponse;
import com.ragagent.knowledge.dto.tag.KnowledgeTagWithStats;
import com.ragagent.knowledge.dto.tag.UpdateTagRequest;
import com.ragagent.knowledge.service.access.ChunkAccessGuard;
import com.ragagent.knowledge.service.management.KnowledgeTagService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * KB 标签 CRUD 面：列表（分页/关键字）、创建、更新、删除（含排除条目）。
 * 读路由 = 拦截器 VIEWER 下限 + {@link ChunkAccessGuard#requireKbAccess}；
 * 写路由 = 所有权判定先行（非创建者且非 Admin+ → 403 纯字符串）再 KB 访问层，
 * 判定顺序为既有契约（契约样例依赖）。
 */
@RestController
@ApiResult
@Tag(name = "Knowledge")
public class KnowledgeTagController {


    private final KnowledgeTagService tagService;
    private final ChunkAccessGuard guard;

    public KnowledgeTagController(KnowledgeTagService tagService,
                                  ChunkAccessGuard guard) {
        this.tagService = tagService;
        this.guard = guard;
    }

    @GetMapping("/api/admin/v1/knowledge-bases/{id}/tags")
    public ResponseEntity<PageResult<KnowledgeTagWithStatsRespVo>> listTags(
            @PathVariable("id") String id,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "pageSize", required = false) String pageSize,
            @RequestParam(value = "keyword", required = false) String keyword) {
        String kbId = LogSanitizer.sanitize(id);
        guard.requireKbAccess(kbId);

        Integer pageValue = page == null ? null : bindPaginationInt(page);
        Integer pageSizeValue = pageSize == null ? null : bindPaginationInt(pageSize);

        PageResult<KnowledgeTagWithStats> pageResult =
                tagService.listTags(kbId, pageValue, pageSizeValue, LogSanitizer.sanitize(keyword));
        return ResponseEntity.ok(PageResult.of(
                KnowledgeAssembler.toVoList(pageResult.items(), x -> KnowledgeAssembler.INSTANCE.toVo(x)),
                pageResult.total(), pageResult.page(), pageResult.pageSize()));
    }

    /** 分页 query：缺省/null 交给 service；非整数 → 400「page: 类型不正确」。 */
    private static int bindPaginationInt(String raw) {
        try {
            return Long.parseLong(raw.trim()) > Integer.MAX_VALUE
                    ? Integer.MAX_VALUE : (int) Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw paramError();
        }
    }

    @PostMapping("/api/admin/v1/knowledge-bases/{id}/tags")
    public ResponseEntity<KnowledgeTagRespVo> createTag(
            @PathVariable("id") String id,
            @Valid @NonNullBody @RequestBody CreateTagRequest req) {
        String kbId = LogSanitizer.sanitize(id);
        guard.requireOwnedKbInCallerSpace(kbId);
        guard.requireKbAccess(kbId);

        var tag = tagService.createTag(kbId,
                LogSanitizer.sanitize(req.name()), LogSanitizer.sanitize(req.color()),
                req.sortOrder() == null ? 0 : req.sortOrder());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(KnowledgeAssembler.INSTANCE.toVo(KnowledgeTagResponse.from(tag)));
    }

    @PutMapping("/api/admin/v1/knowledge-bases/{id}/tags/{tagId}")
    public ResponseEntity<KnowledgeTagRespVo> updateTag(
            @PathVariable("id") String id,
            @PathVariable("tagId") String tagIdParam,
            @Valid @NonNullBody @RequestBody UpdateTagRequest req) {
        String kbId = LogSanitizer.sanitize(id);
        guard.requireOwnedKbInCallerSpace(kbId);
        guard.requireKbAccess(kbId);

        String tagId = tagService.resolveTagId(LogSanitizer.sanitize(tagIdParam));
        var tag = tagService.updateTag(tagId, req.name(), req.color(), req.sortOrder());
        return ResponseEntity.ok(KnowledgeAssembler.INSTANCE.toVo(KnowledgeTagResponse.from(tag)));
    }

    @DeleteMapping("/api/admin/v1/knowledge-bases/{id}/tags/{tagId}")
    public ApiResponse<Void> deleteTag(
            @PathVariable("id") String id,
            @PathVariable("tagId") String tagIdParam,
            @RequestParam(value = "force", required = false) String force,
            @RequestParam(value = "contentOnly", required = false) String contentOnly,
            @RequestBody(required = false) DeleteTagRequest request) {
        String kbId = LogSanitizer.sanitize(id);
        guard.requireOwnedKbInCallerSpace(kbId);
        guard.requireKbAccess(kbId);

        String tagId = tagService.resolveTagId(LogSanitizer.sanitize(tagIdParam));
        boolean forceFlag = "true".equals(force);
        boolean contentOnlyFlag = "true".equals(contentOnly);

        // body 可整体省略；excludeIds 缺省 = 不排除任何条目
        List<Long> excludeIds = request == null ? null : request.excludeIds();

        // exclude_ids → chunk UUID 解析与作用域校验
        List<String> excludeUUIDs = tagService.resolveExcludeUUIDs(kbId, excludeIds);

        tagService.deleteTag(tagId, forceFlag, contentOnlyFlag, excludeUUIDs);
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }



    /** 400 信封（分页 headline + 字段级说明）。 */
    private static BizException paramError() {
        return new BizException(AppError.of(FrameworkCode.PAGINATION_INVALID, 400)
                .withDetails(LocalizedText.of(KnowledgeCode.DETAIL_FIELD_TYPE, "page")));
    }

}
