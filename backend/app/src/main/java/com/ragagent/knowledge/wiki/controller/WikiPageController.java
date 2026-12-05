package com.ragagent.knowledge.wiki.controller;

import static com.ragagent.knowledge.wiki.controller.WikiErrorMapper.internal;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.atoi;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.atoiOrNull;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.currentTenantId;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.getSlugParam;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.hasParam;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.parseWikiCategoryPath;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.q;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.query;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.trimSpace;

import com.ragagent.audit.api.WikiActivityAudit;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.framework.web.RequestFields;
import com.ragagent.framework.web.error.StaticErrorRenderer;
import com.ragagent.knowledge.api.kb.KnowledgeBaseLookup;
import com.ragagent.knowledge.wiki.WikiConstants;
import com.ragagent.knowledge.wiki.api.WikiCode;
import com.ragagent.knowledge.wiki.api.WikiPageNotFoundException;
import com.ragagent.knowledge.wiki.api.WikiPageRevisionResult;
import com.ragagent.knowledge.wiki.api.WikiPageUpdateResult;
import com.ragagent.knowledge.wiki.domain.WikiPage;
import com.ragagent.knowledge.wiki.domain.page.WikiPageConflictException;
import com.ragagent.knowledge.wiki.domain.page.WikiPageListRequest;
import com.ragagent.knowledge.wiki.domain.page.WikiPageListResponse;
import com.ragagent.knowledge.wiki.domain.page.WikiPageRevertRequest;
import com.ragagent.knowledge.wiki.domain.page.WikiPageRevision;
import com.ragagent.knowledge.wiki.domain.page.WikiPageRevisionListResponse;
import com.ragagent.knowledge.wiki.domain.page.WikiPageUpdateRequest;
import com.ragagent.knowledge.wiki.dto.WikiPageCreateRequest;
import com.ragagent.knowledge.wiki.dto.WikiPageEditConflictResponse;
import com.ragagent.knowledge.wiki.service.page.WikiEditContext;
import com.ragagent.knowledge.wiki.service.page.WikiPageService;
import com.ragagent.knowledge.wiki.service.page.WikiRevertToCurrentVersionException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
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
 * Wiki 页面的 HTTP 层。
 *
 * <p><b>响应形态（逐端点保持原样，不要"统一"它们）</b>：</p>
 * <ol>
 *   <li><b>实体直出</b>：直接序列化领域对象，
 *       键序 = 领域字段声明序（Jackson 默认序；已摘键序注解，键序天然跟随声明），
 *       <b>没有</b> {@code {data,success}} 信封。wiki 层几乎所有端点都是这个形态。</li>
 *   <li><b>raw JSON map 直出</b>：{@code {"message":...}}（UpdateIssueStatus / RebuildLinks）、
 *       {@code {"fixed":N,"message":...}}（AutoFix）、{@code {"pages":[...]}}（SearchPages）、
 *       {@code {"current_version":N,"error":...}}（UpdatePage 的乐观锁冲突）。
 *       raw JSON map 按<b>键字母序</b>输出，用 LinkedHashMap 按字母序插入保证。</li>
 *   <li><b>裸数组</b>：ListIssues 的响应就是问题数组本身。</li>
 *   <li><b>错误形态</b>：业务失败统一抛 {@link com.ragagent.framework.error.BizException}
 *       （业务码 + HTTP 语义），由 GlobalExceptionHandler 按请求语言渲染成统一错误外壳。
 *       唯一保留 raw map 的错误是 UpdatePage 乐观锁冲突的
 *       {@code {"currentVersion":N,"error":...}}（HTTP 409，键字母序）。</li>
 * </ol>
 *
 * <p>错误文案按业务码 {@code code_<十位码>} 从资源取，不在控制器里拼接；
 * 未归类的服务异常由 {@link WikiErrorMapper#internal} 收敛为稳定文案，原始诊断只进日志。</p>
 *
 * <p><b>守卫矩阵</b>（角色下限在 WebConfig 里注册）：</p>
 * <pre>
 * 读端点：Viewer+ 角色 + KB 读权限  （同租户可读；跨租户经 org-share / shared-agent 只读授予）
 * 写端点：创建者本人或 Admin+（否则 403）+ KB 写权限
 * </pre>
 * <p>Java 的 {@code RoutePolicyInterceptor} 只能表达"角色下限"，无法表达 KB 访问的
 * "own / org-shared / via shared agent" 解析，故 <b>KB 访问与所有权判定由 {@link WikiKbAccessGuard} 承接</b>，
 * 角色下限仍由 WebConfig 注册的规则负责。跨空间授予路径不实现（见 HANDOFF 11.1 第 1 条）——非本租户一律拒绝。</p>
 *
 * <p><b>⚠️ 通配 slug</b>：catch-all 路径参数捕获值<b>带前导 "/"</b>，
 * 取用前要先剥掉再去首尾空白清洗，见 {@code getSlugParam}。</p>
 *
 * <p><b>实现边界</b>：</p>
 * <ul>
 *   <li>图谱的"熟悉知识"叠加层（FamiliarKnowledgeIDs）无对应模块 → 该字段恒为 null。</li>
 *   <li>审计埋点由 {@link WikiActivityAudit} 接缝承接；实现 bean
 *       （{@code com.ragagent.audit.service.WikiActivityAuditRecorder}）由审计模块提供，
 *       缺失时才退化为 debug 日志。</li>
 *   <li>空结果统一走 DTO/服务层既有的"空列表"归一
 *       （ListIssues / SearchPages / ListPages 的空结果）。</li>
 *   <li>请求体 JSON 语法错误回稳定文案，Jackson 诊断只进日志。</li>
 *   <li><b>写路径规则</b>：跨租户 creator 查不到 → 透传，org-share 的
 *       Editor 角色可写；共享 agent 分支对 Editor 不可达。同租户写仍走创建者/Admin+。</li>
 * </ul>
 *
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/knowledgebase/{kbId}/wiki", "/api/open/v1/knowledgebase/{kbId}/wiki"})
@Tag(name = "Wiki")
public class WikiPageController {

    private final WikiKbAccessGuard kbGuard;
    private final WikiPageService wikiService;
    private final WikiActivityRecorder activity;

    public WikiPageController(WikiPageService wikiService,
                              KnowledgeBaseLookup kbLookup,
                              ObjectProvider<WikiActivityAudit> activityAudit) {
        this.kbGuard = new WikiKbAccessGuard(kbLookup);
        this.wikiService = wikiService;
        this.activity = new WikiActivityRecorder(activityAudit);
    }

    // ── 页面 CRUD ──

    /**
     * 页面列表——读端点（Viewer+ 角色 + KB 读权限）。
     *
     * <p>{@code folder_id} 的<b>存在性</b>有语义：显式存在但为空 = 根目录（{@code folder_id = ''}，领域侧为 0），
     * 完全缺席 = 不过滤。用 {@code request.getParameterMap().containsKey} 区分两者。</p>
     */
    @GetMapping("/pages")
    public ResponseEntity<WikiPageListResponse> listPages(@PathVariable("kbId") String kbId, HttpServletRequest request) {
        kbGuard.requireWikiKB(kbId, false);

        int page = atoi(query(request, "page", "1"));
        int pageSize = atoi(query(request, "pageSize", "20"));
        List<String> categoryPath = parseWikiCategoryPath(q(request, "categoryPath"));

        // "提供了空值" vs "没提供"是两种不同语义
        String folderId = null;
        if (hasParam(request, "folderId")) {
            folderId = trimSpace(request.getParameter("folderId"));
        }

        // 解析成功且 >= 0 才生效
        Integer categoryDepth = null;
        String rawDepth = q(request, "categoryDepth");
        if (!rawDepth.isEmpty()) {
            Integer depth = atoiOrNull(rawDepth);
            if (depth != null && depth >= 0) {
                categoryDepth = depth;
            }
        }

        WikiPageListRequest req = new WikiPageListRequest();
        req.setKnowledgeBaseId(IdCodec.required(kbId, "knowledge_base_id"));
        req.setPageType(q(request, "pageType"));
        req.setStatus(q(request, "status"));
        req.setQuery(q(request, "query"));
        req.setFolderId(folderId == null ? null
                : IdCodec.optional(folderId, "folder_id") == null ? 0L
                : IdCodec.optional(folderId, "folder_id"));
        req.setCategoryPath(categoryPath);
        req.setCategoryDepth(categoryDepth);
        req.setPage(page);
        req.setPageSize(pageSize);
        req.setSortBy(query(request, "sortBy", "updated_at"));
        req.setSortOrder(query(request, "sortOrder", "desc"));

        WikiPageListResponse resp;
        try {
            resp = wikiService.listPages(req);
        } catch (RuntimeException e) {
            throw internal(e);
        }
        return ResponseEntity.ok(resp);
    }

    /**
     * 新建页面——写端点（创建者/Admin+ + KB 写权限）。
     *
     * <p>请求体直接绑定 {@link WikiPage}（没有独立的 CreateRequest），
     * 且 {@code page_type} / {@code status} 只在<b>非空</b>时校验合法性。</p>
     */
    @PostMapping("/pages")
    public ResponseEntity<WikiPage> createPage(@PathVariable("kbId") String kbId,
                                        @RequestBody(required = false) WikiPageCreateRequest request) {
        kbGuard.requireWikiKB(kbId, true);
        long tenantId = currentTenantId();
        if (request == null) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400, "EOF");
        }

        WikiPage page = toPage(request);
        page.setKnowledgeBaseId(IdCodec.required(kbId, "knowledge_base_id"));
        page.setTenantId(tenantId);
        page.setPageType(trimSpace(page.getPageType()));
        page.setStatus(trimSpace(page.getStatus()));
        if (!page.getPageType().isEmpty() && !WikiConstants.isValidPageType(page.getPageType())) {
            throw BizException.of(WikiCode.PAGE_TYPE_INVALID, 400, page.getPageType());
        }
        if (!page.getStatus().isEmpty() && !WikiConstants.isValidPageStatus(page.getStatus())) {
            throw BizException.of(WikiCode.STATUS_INVALID, 400, page.getStatus());
        }

        WikiPage created;
        try {
            // 以"用户编辑"来源标记包裹这次 CreatePage
            created = WikiEditContext.callWith(WikiConstants.EDIT_SOURCE_USER,
                    () -> wikiService.createPage(page));
        } catch (RuntimeException e) {
            throw internal(e);
        }

        activity.recordManualWikiActivity(created, "manual_create");
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /**
     * 页面详情——读端点（Viewer+ 角色 + KB 读权限）。
     * 路径是 catch-all，slug 可以多段（{@code entity/acme}）。
     */
    @GetMapping("/pages/{*slug}")
    public ResponseEntity<WikiPage> getPage(@PathVariable("kbId") String kbId,
                                     @PathVariable(value = "slug", required = false) String slugParam) {
        kbGuard.requireWikiKB(kbId, false);

        String slug = getSlugParam(slugParam);
        if (slug.isEmpty()) {
            throw BizException.of(WikiCode.SLUG_REQUIRED, 400);
        }

        WikiPage page;
        try {
            page = wikiService.getPageBySlug(IdCodec.required(kbId, "knowledge_base_id"), slug);
        } catch (WikiPageNotFoundException e) {
            throw BizException.of(WikiCode.PAGE_NOT_FOUND, 404);
        } catch (RuntimeException e) {
            throw internal(e);
        }
        return ResponseEntity.ok(page);
    }

    /**
     * 更新页面——写端点（创建者/Admin+ + KB 写权限）。
     *
     * <p>部分更新：缺席字段保留库中值（
     * {@link WikiPageUpdateRequest} record 用 null 表达缺席）。{@code version &gt; 0} 时是
     * 乐观锁护栏，与库中版本不符则 409 并<b>附带当前版本</b>供客户端重载。</p>
     *
     * <p>⚠️ 409 的 body 是 raw JSON map → <b>键字母序</b>：{@code current_version} 在 {@code error} 之前。</p>
     */
    @PutMapping("/pages/{*slug}")
    public ResponseEntity<WikiPageUpdateResult> updatePage(@PathVariable("kbId") String kbId,
                                        @PathVariable(value = "slug", required = false) String slugParam,
                                        @RequestBody(required = false) WikiPageUpdateRequest request,
                                        HttpServletRequest httpRequest) {
        kbGuard.requireWikiKB(kbId, true);

        String slug = getSlugParam(slugParam);
        if (slug.isEmpty()) {
            throw BizException.of(WikiCode.SLUG_REQUIRED, 400);
        }
        if (request == null) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400, "EOF");
        }


        // 以"用户编辑"来源标记覆盖整段读写
        return WikiEditContext.callWith(WikiConstants.EDIT_SOURCE_USER,
                () -> applyPageUpdate(kbId, slug, request, httpRequest));
    }


    private ResponseEntity<WikiPageUpdateResult> applyPageUpdate(String kbId, String slug, WikiPageUpdateRequest req,
                                              HttpServletRequest request) {
        WikiPage existing;
        try {
            existing = wikiService.getPageBySlug(IdCodec.required(kbId, "knowledge_base_id"), slug);
        } catch (WikiPageNotFoundException e) {
            throw BizException.of(WikiCode.PAGE_NOT_FOUND, 404);
        } catch (RuntimeException e) {
            throw internal(e);
        }

        int previousVersion = existing.getVersion();
        if (req.version() > 0 && req.version() != previousVersion) {
            // 键字母序：current_version < error
            return ResponseEntity.status(HttpStatus.CONFLICT).body(
                    new WikiPageEditConflictResponse(previousVersion,
                            StaticErrorRenderer.render(WikiCode.EDIT_CONFLICT, request)));
        }

        // 把提交的字段合并到库里那份：服务的更新语义是
        // "完整的目标状态"，喂半空的结构体会把真实数据清掉。
        if (req.title() != null) {
            existing.setTitle(trimSpace(req.title()));
        }
        if (req.content() != null) {
            existing.setContent(req.content());
        }
        if (req.summary() != null) {
            existing.setSummary(req.summary());
        }
        if (req.pageType() != null) {
            existing.setPageType(trimSpace(req.pageType()));
            if (!WikiConstants.isValidPageType(existing.getPageType())) {
                throw BizException.of(WikiCode.PAGE_TYPE_INVALID, 400, existing.getPageType());
            }
        }
        if (req.status() != null) {
            existing.setStatus(trimSpace(req.status()));
            if (!WikiConstants.isValidPageStatus(existing.getStatus())) {
                throw BizException.of(WikiCode.STATUS_INVALID, 400, existing.getStatus());
            }
        }
        if (req.aliases() != null) {
            existing.setAliases(new ArrayList<>(req.aliases()));
        }

        WikiPage updated;
        try {
            updated = wikiService.updatePage(existing);
        } catch (WikiPageNotFoundException e) {
            throw BizException.of(WikiCode.PAGE_NOT_FOUND, 404);
        } catch (WikiPageConflictException e) {
            throw BizException.of(WikiCode.PAGE_CONFLICT, 409);
        } catch (RuntimeException e) {
            throw internal(e);
        }

        if (updated.getVersion() != previousVersion) {
            activity.recordManualWikiActivity(updated, "manual_edit");
        }
        return ResponseEntity.ok(updated);
    }

    /**
     * 删除页面——写端点（创建者/Admin+ + KB 写权限）。
     *
     * <p>先读一次（好让活动流带上被删页面的标题），读取失败被<b>刻意忽略</b>；
     * 真正的删除失败才报 404。</p>
     */
    @DeleteMapping("/pages/{*slug}")
    public ResponseEntity<ApiResponse<Void>> deletePage(@PathVariable("kbId") String kbId,
                                        @PathVariable(value = "slug", required = false) String slugParam) {
        kbGuard.requireWikiKB(kbId, true);

        String slug = getSlugParam(slugParam);
        if (slug.isEmpty()) {
            throw BizException.of(WikiCode.SLUG_REQUIRED, 400);
        }

        WikiPage page = null;
        try {
            page = wikiService.getPageBySlug(IdCodec.required(kbId, "knowledge_base_id"), slug);
        } catch (RuntimeException ignored) {
            // 读取失败刻意忽略（只影响活动流里的标题）
        }

        try {
            wikiService.deletePage(IdCodec.required(kbId, "knowledge_base_id"), slug);
        } catch (WikiPageNotFoundException e) {
            throw BizException.of(WikiCode.PAGE_NOT_FOUND, 404);
        } catch (RuntimeException e) {
            throw internal(e);
        }

        activity.recordManualWikiActivity(page, "manual_delete");
        return ResponseEntity.ok(ApiResponse.ok());   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }

    // ── 修订历史 ──

    /**
     * 修订历史——读端点（Viewer+ 角色 + KB 读权限）。
     *
     * <p>两种模式共用一个 GET：带 {@code version} 时返回<b>单条含 content</b> 的快照，
     * 否则返回最新在前的列表（省略 content）+ 当前版本。</p>
     */
    @GetMapping("/revisions/{*slug}")
    public ResponseEntity<WikiPageRevisionResult> listRevisions(@PathVariable("kbId") String kbId,
                                           @PathVariable(value = "slug", required = false) String slugParam,
                                           HttpServletRequest request) {
        kbGuard.requireWikiKB(kbId, false);

        String slug = getSlugParam(slugParam);
        if (slug.isEmpty()) {
            throw BizException.of(WikiCode.SLUG_REQUIRED, 400);
        }

        String rawVersion = request.getParameter("version");
        if (rawVersion != null && !rawVersion.isEmpty()) {
            Integer version = atoiOrNull(rawVersion);
            if (version == null || version < 1) {
                throw BizException.of(WikiCode.VERSION_INVALID, 400);
            }
            WikiPageRevision rev;
            try {
                rev = wikiService.getRevision(IdCodec.required(kbId, "knowledge_base_id"), slug, version);
            } catch (WikiPageNotFoundException e) {
                throw BizException.of(WikiCode.REVISION_NOT_FOUND, 404);
            } catch (RuntimeException e) {
                throw internal(e);
            }
            return ResponseEntity.ok(rev);
        }

        int limit = atoi(query(request, "limit", "50"));
        if (limit < 1) {
            limit = 50;
        }
        if (limit > 200) {
            limit = 200;
        }
        int offset = atoi(query(request, "offset", "0"));
        if (offset < 0) {
            offset = 0;
        }

        WikiPageRevisionListResponse resp;
        try {
            resp = wikiService.listRevisions(IdCodec.required(kbId, "knowledge_base_id"), slug, limit, offset);
        } catch (WikiPageNotFoundException e) {
            throw BizException.of(WikiCode.PAGE_NOT_FOUND, 404);
        } catch (RuntimeException e) {
            throw internal(e);
        }
        return ResponseEntity.ok(resp);
    }

    /**
     * 回滚页面——写端点（创建者/Admin+ + KB 写权限）。
     *
     * <p>slug 走请求体（层级 slug 会和 catch-all 路由冲突，同 move-page）。回滚是
     * <b>一次普通编辑</b>：回滚前状态会被快照、版本号前进。</p>
     *
     * <p>⚠️ "回滚到的就是当前版本"错误 → <b>400</b>（不是 500）。</p>
     */
    @PostMapping("/revert")
    public ResponseEntity<WikiPage> revertPage(@PathVariable("kbId") String kbId,
                                        @RequestBody(required = false) WikiPageRevertRequest req) {
        kbGuard.requireWikiKB(kbId, true);
        if (req == null) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400, "EOF");
        }
        List<String> missing = new ArrayList<>();
        if (req.slug() == null || req.slug().isEmpty()) {
            missing.add(RequestFields.message("Slug", "required"));
        }
        if (req.version() == 0) {
            missing.add(RequestFields.message("Version", "required"));
        }
        if (!missing.isEmpty()) {
            throw BizException.of(WikiCode.REQUEST_BODY_INVALID, 400, String.join("\n", missing));
        }

        String slug = trimSpace(req.slug());
        if (slug.isEmpty()) {
            throw BizException.of(WikiCode.SLUG_REQUIRED, 400);
        }
        if (req.version() < 1) {
            throw BizException.of(WikiCode.VERSION_INVALID, 400);
        }

        WikiPage updated;
        try {
            // 回滚编辑以"revert"来源归属这次编辑
            updated = wikiService.revertPageToVersion(IdCodec.required(kbId, "knowledge_base_id"), slug, req.version());
        } catch (WikiPageNotFoundException e) {
            throw BizException.of(WikiCode.PAGE_OR_REVISION_NOT_FOUND, 404);
        } catch (WikiPageConflictException e) {
            throw BizException.of(WikiCode.PAGE_CONFLICT, 409);
        } catch (WikiRevertToCurrentVersionException e) {
            throw BizException.of(WikiCode.REVERT_CURRENT_VERSION, 400);
        } catch (RuntimeException e) {
            throw internal(e);
        }

        activity.recordManualWikiActivity(updated, "revert");
        return ResponseEntity.ok(updated);
    }

    // ── 守卫 / 校验 ──

    private static WikiPage toPage(WikiPageCreateRequest request) {
        WikiPage page = new WikiPage();
        page.setSlug(request.slug());
        page.setTitle(request.title());
        page.setPageType(request.pageType());
        page.setStatus(request.status());
        page.setContent(request.content());
        page.setSummary(request.summary());
        page.setAliases(request.aliases());
        page.setParentSlug(request.parentSlug());
        page.setFolderId(IdCodec.optional(request.folderId(), "folder_id") == null
                ? 0L : IdCodec.optional(request.folderId(), "folder_id"));
        page.setCategoryPath(request.categoryPath());
        page.setSortOrder(request.sortOrder());
        page.setPageMetadata(request.pageMetadata());
        return page;
    }
}
