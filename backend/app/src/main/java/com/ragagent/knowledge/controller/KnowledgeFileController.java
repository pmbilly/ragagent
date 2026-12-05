package com.ragagent.knowledge.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.text.ContentTypeByFilename;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.NonNullBody;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.dto.chunk.UpdateImageInfoRequest;
import com.ragagent.knowledge.service.access.KnowledgeRouteGuards;
import com.ragagent.knowledge.service.management.KnowledgeFileService;
import com.ragagent.storage.fileserve.FileTransport;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识文档文件面：下载、预览与分块图片信息更新。
 * 守卫链与 {@link KnowledgeController} 相同（见 {@link KnowledgeRouteGuards}）。
 */
@RestController
@ApiResult
@RequestMapping("/api/admin/v1")
@Tag(name = "Knowledge")
public class KnowledgeFileController {

    private final KnowledgeFileService fileService;
    private final KnowledgeRouteGuards guards;

    public KnowledgeFileController(KnowledgeFileService fileService,
                                   KnowledgeRouteGuards guards) {
        this.fileService = fileService;
        this.guards = guards;
    }

    /** Contributor 路由门 + KBAccessWrite + handler 内 Editor 检查（守卫链 write 分支）。 */
    @GetMapping("/knowledge/{id}/download")
    public void downloadKnowledgeFile(@PathVariable("id") String id,
                                      HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, false, true);
        KnowledgeFileService.KnowledgeFileStream file = fileService.openKnowledgeFile(safeId);
        response.setHeader("Content-Description", "File Transfer");
        response.setHeader("Content-Transfer-Encoding", "binary");
        response.setHeader("Expires", "0");
        FileTransport.serve(response, request, file.opened(), new FileTransport.Options(
                file.filename(), true, "application/octet-stream",
                KnowledgeRouteGuards.contentDisposition("attachment",
                        KnowledgeRouteGuards.safeFilename(file.filename())),
                "private, no-store", file.opened().size()));
    }

    /** Viewer + KBAccessRead，Content-Type 按扩展名。 */
    @GetMapping("/knowledge/{id}/preview")
    public void previewKnowledgeFile(@PathVariable("id") String id,
                                     HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        String safeId = requireKnowledgeId(id);
        guards.resolveKnowledgeByGuard(safeId, false);
        KnowledgeFileService.KnowledgeFileStream file = fileService.openKnowledgeFile(safeId);
        ContentTypeByFilename.Record safe = ContentTypeByFilename.safe(file.filename());
        FileTransport.serve(response, request, file.opened(), new FileTransport.Options(
                file.filename(), !safe.inline(), safe.contentType(),
                KnowledgeRouteGuards.contentDisposition(safe.inline() ? "inline" : "attachment",
                        KnowledgeRouteGuards.safeFilename(file.filename())),
                "private, no-store", file.opened().size()));
    }

    /** 更新分块图片信息（无响应体）。 */
    @PutMapping("/knowledge/image/{id}/{chunkId}")
    public ApiResponse<Void> updateImageInfo(
            @PathVariable("id") String id,
            @PathVariable("chunkId") String chunkId,
            @Valid @NonNullBody @RequestBody UpdateImageInfoRequest req) {
        String safeId = requireKnowledgeId(id);
        String safeChunkId = LogSanitizer.sanitize(chunkId);
        if (safeChunkId.isEmpty()) {
            throw BizException.of(KnowledgeCode.CHUNK_ID_REQUIRED, 400);
        }
        guards.resolveKnowledgeByGuard(safeId, true);
        String imageInfo = req.imageInfo() == null ? "" : req.imageInfo();
        fileService.updateImageInfo(safeId, safeChunkId, imageInfo);
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    private String requireKnowledgeId(String id) {
        String safeId = LogSanitizer.sanitize(id);
        if (safeId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KNOWLEDGE_ID_REQUIRED, 400);
        }
        return safeId;
    }
}
