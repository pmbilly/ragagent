package com.ragagent.knowledge.wiki.controller;

import static com.ragagent.knowledge.wiki.controller.WikiErrorMapper.internal;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.currentTenantId;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.sanitize;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.trimSpace;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.RequestFields;
import com.ragagent.knowledge.api.kb.KnowledgeBaseLookup;
import com.ragagent.knowledge.wiki.api.WikiCode;
import com.ragagent.knowledge.wiki.domain.WikiPage;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolder;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderCreateRequest;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderListResponse;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNode;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderUpdateRequest;
import com.ragagent.knowledge.wiki.domain.page.WikiPageMoveRequest;
import com.ragagent.knowledge.wiki.service.page.WikiPageService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * 文件夹资源端点的执行体：目录列表/新建/改名移动/删除，以及 move-page
 * （页面 slug 走请求体——层级 slug 会撞 catch-all 路由）。
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/knowledgebase/{kbId}/wiki", "/api/open/v1/knowledgebase/{kbId}/wiki"})
@Tag(name = "Wiki")
public class WikiFolderController {

    private final WikiPageService wikiService;
    private final WikiKbAccessGuard kbGuard;

    public WikiFolderController(WikiPageService wikiService,
                                KnowledgeBaseLookup kbLookup) {
        this.wikiService = wikiService;
        this.kbGuard = new WikiKbAccessGuard(kbLookup);
    }

    /**
     * 目录列表——读端点（Viewer+ 角色 + KB 读权限）。
     *
     * <p>空结果显式归一成 {@code []}，所以响应是 {@code "folders":[]} 而不是 null。</p>
     */
    @GetMapping("/folders")
    public ResponseEntity<WikiFolderListResponse> listFolders(@PathVariable("kbId") String kbId, HttpServletRequest request) {
        kbGuard.requireWikiKB(kbId, false);

        String parentId = trimSpace(request.getParameter("parentId"));
        List<String> pageTypes = new ArrayList<>();
        String raw = trimSpace(request.getParameter("pageTypes"));
        if (!raw.isEmpty()) {
            for (String part : raw.split(",", -1)) {
                String p = trimSpace(part);
                if (!p.isEmpty()) {
                    pageTypes.add(p);
                }
            }
        }

        List<WikiFolderNode> folders;
        try {
            folders = wikiService.listChildFolders(
                    IdCodec.required(kbId, "knowledge_base_id"), folderId(parentId), pageTypes);
        } catch (RuntimeException e) {
            throw internal(e);
        }
        if (folders == null) {
            folders = new ArrayList<>();
        }

        WikiFolderListResponse resp = new WikiFolderListResponse();
        resp.setParentId(parentId);
        resp.setFolders(folders);
        return ResponseEntity.ok(resp);
    }

    /** 新建目录——写端点（创建者/Admin+ + KB 写权限）；201。 */
    @PostMapping("/folders")
    public ResponseEntity<WikiFolder> createFolder(@PathVariable("kbId") String kbId,
                                          @RequestBody(required = false) WikiFolderCreateRequest req) {
        kbGuard.requireWikiKB(kbId, true);
        if (req == null) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400, "EOF");
        }
        WikiFolder folder;
        try {
            // 只 trim parentID，name 原样交给服务层（服务层自己 trim 并校验）
            folder = wikiService.createFolder(IdCodec.required(kbId, "knowledge_base_id"),
                    currentTenantId(), folderId(trimSpace(req.parentId())), req.name());
        } catch (RuntimeException e) {
            throw WikiErrorMapper.mapFolderError(e);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(folder);
    }

    /** 重命名/移动目录——写端点（创建者/Admin+ + KB 写权限）。 */
    @PutMapping("/folders/{folderId}")
    public ResponseEntity<WikiFolder> updateFolder(@PathVariable("kbId") String kbId,
                                          @PathVariable("folderId") String folderIdParam,
                                          @RequestBody(required = false) WikiFolderUpdateRequest req) {
        kbGuard.requireWikiKB(kbId, true);

        String folderId = sanitize(folderIdParam);
        if (folderId.isEmpty()) {
            throw BizException.of(WikiCode.FOLDER_ID_REQUIRED, 400);
        }
        if (req == null) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400, "EOF");
        }

        WikiFolder folder;
        try {
            // 只 trim parentID；name 原样（空串 = 不改名）
            folder = wikiService.renameOrMoveFolder(
                    IdCodec.required(kbId, "knowledge_base_id"),
                    IdCodec.required(folderId, "folder_id"), req.name(),
                    req.moveParent() ? folderId(trimSpace(req.parentId())) : null,
                    req.moveParent());
        } catch (RuntimeException e) {
            throw WikiErrorMapper.mapFolderError(e);
        }
        return ResponseEntity.ok(folder);
    }

    /** 删除目录——写端点（创建者/Admin+ + KB 写权限）；204。 */
    @DeleteMapping("/folders/{folderId}")
    public ResponseEntity<ApiResponse<Void>> deleteFolder(@PathVariable("kbId") String kbId,
                                          @PathVariable("folderId") String folderIdParam) {
        kbGuard.requireWikiKB(kbId, true);

        String folderId = sanitize(folderIdParam);
        if (folderId.isEmpty()) {
            throw BizException.of(WikiCode.FOLDER_ID_REQUIRED, 400);
        }
        try {
            wikiService.deleteFolder(IdCodec.required(kbId, "knowledge_base_id"),
                    IdCodec.required(folderId, "folder_id"));
        } catch (RuntimeException e) {
            throw WikiErrorMapper.mapFolderError(e);
        }
        return ResponseEntity.ok(ApiResponse.ok());   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    /**
     * 移动页面——写端点（创建者/Admin+ + KB 写权限）。
     * 页面 slug 在请求体里（层级 slug 会撞 catch-all 路由）。
     */
    @PutMapping("/move-page")
    public ResponseEntity<WikiPage> movePage(@PathVariable("kbId") String kbId,
                                      @RequestBody(required = false) WikiPageMoveRequest req) {
        kbGuard.requireWikiKB(kbId, true);
        if (req == null) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400, "EOF");
        }
        if (req.slug() == null || req.slug().isEmpty()) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400,
                    RequestFields.message("Slug", "required"));
        }

        String slug = trimSpace(req.slug());
        if (slug.isEmpty()) {
            // 必填校验已挡住空 slug，此分支实际不可达（防御性保留）
            throw BizException.of(WikiCode.SLUG_REQUIRED, 400);
        }

        WikiPage page;
        try {
            page = wikiService.movePage(IdCodec.required(kbId, "knowledge_base_id"), slug,
                    folderId(trimSpace(req.folderId())));
        } catch (RuntimeException e) {
            throw WikiErrorMapper.mapFolderError(e);
        }
        return ResponseEntity.ok(page);
    }

    private static long folderId(String raw) {
        return raw == null || raw.isEmpty() ? 0L : IdCodec.required(raw, "folder_id");
    }
}
