package com.ragagent.knowledge.wiki.controller;

import static com.ragagent.knowledge.wiki.controller.WikiErrorMapper.internal;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.atoi;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.atoiOrNull;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.q;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.query;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.trimSpace;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.knowledge.api.kb.KnowledgeBaseLookup;
import com.ragagent.knowledge.wiki.api.WikiCode;
import com.ragagent.knowledge.wiki.api.WikiIndex;
import com.ragagent.knowledge.wiki.domain.WikiPage;
import com.ragagent.knowledge.wiki.domain.graph.WikiGraph;
import com.ragagent.knowledge.wiki.domain.page.WikiStats;
import com.ragagent.knowledge.wiki.dto.WikiPageSearchResponse;
import com.ragagent.knowledge.wiki.service.page.WikiPageService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 索引/图谱/统计/检索端点的执行体。图谱查询参数边界（上限与静默夹紧）随簇在此声明。
 */
@RestController
@ApiResult
@RequestMapping({"/api/admin/v1/knowledgebase/{kbId}/wiki", "/api/open/v1/knowledgebase/{kbId}/wiki"})
@Tag(name = "Wiki")
public class WikiStatsController {

    // ── 图谱查询参数边界 ──
    /** 默认节点上限 */
    static final int GRAPH_DEFAULT_LIMIT = 500;
    /** 节点数硬上限 */
    static final int GRAPH_MAX_LIMIT = 2000;
    /** ego 深度硬上限 */
    static final int GRAPH_MAX_DEPTH = 3;
    /** ego 深度默认值 */
    static final int GRAPH_DEFAULT_DEPTH = 1;

    private final WikiPageService wikiService;
    private final WikiKbAccessGuard kbGuard;

    public WikiStatsController(WikiPageService wikiService,
                               KnowledgeBaseLookup kbLookup) {
        this.wikiService = wikiService;
        this.kbGuard = new WikiKbAccessGuard(kbLookup);
    }

    /**
     * 索引页——读端点（Viewer+ 角色 + KB 读权限）。
     *
     * <p>{@code limit} 只在"解析成功且 &gt; 0"时才采用（解析失败静默回落 50），
     * 上限由服务层夹到 200。</p>
     */
    @GetMapping("/index")
    public ResponseEntity<WikiIndex.Response> getIndex(@PathVariable("kbId") String kbId, HttpServletRequest request) {
        kbGuard.requireWikiKB(kbId, false);

        List<String> pageTypes = new ArrayList<>();
        String rawTypes = request.getParameter("types");
        if (rawTypes != null && !rawTypes.isEmpty()) {
            for (String t : rawTypes.split(",", -1)) {
                String trimmed = trimSpace(t);
                if (!trimmed.isEmpty()) {
                    pageTypes.add(trimmed);
                }
            }
        }

        int limit = 50;
        String rawLimit = request.getParameter("limit");
        if (rawLimit != null && !rawLimit.isEmpty()) {
            Integer v = atoiOrNull(rawLimit);
            if (v != null && v > 0) {
                limit = v;
            }
        }

        WikiIndex.Response resp;
        try {
            resp = wikiService.getIndexView(IdCodec.required(kbId, "knowledge_base_id"),
                    pageTypes, limit, q(request, "cursor"));
        } catch (RuntimeException e) {
            throw internal(e);
        }
        return ResponseEntity.ok(resp);
    }

    /**
     * 图谱——读端点（Viewer+ 角色 + KB 读权限）。
     *
     * <p>参数校验顺序固定：mode → center（仅 ego）→ depth → limit → types。
     * depth / limit 的"非正整数"是 400，超上限则<b>静默夹紧</b>而不是报错。</p>
     *
     * <p>"熟悉知识"叠加层（FamiliarKnowledgeIDs）无对应模块 → 传 null（空值分支）。</p>
     */
    @GetMapping("/graph")
    public ResponseEntity<WikiGraph.Data> getGraph(@PathVariable("kbId") String kbId, HttpServletRequest request) {
        kbGuard.requireWikiKB(kbId, false);

        String mode = trimSpace(request.getParameter("mode"));
        if (mode.isEmpty()) {
            mode = WikiGraph.MODE_OVERVIEW;
        }
        if (!WikiGraph.MODE_OVERVIEW.equals(mode) && !WikiGraph.MODE_EGO.equals(mode)) {
            throw BizException.of(WikiCode.GRAPH_MODE_INVALID, 400);
        }

        String center = trimSpace(request.getParameter("center"));
        if (WikiGraph.MODE_EGO.equals(mode) && center.isEmpty()) {
            throw BizException.of(WikiCode.GRAPH_CENTER_REQUIRED, 400);
        }

        int depth = GRAPH_DEFAULT_DEPTH;
        String rawDepth = request.getParameter("depth");
        if (rawDepth != null && !rawDepth.isEmpty()) {
            Integer parsed = atoiOrNull(rawDepth);
            if (parsed == null || parsed < 1) {
                throw BizException.of(WikiCode.GRAPH_DEPTH_INVALID, 400);
            }
            if (parsed > GRAPH_MAX_DEPTH) {
                parsed = GRAPH_MAX_DEPTH;
            }
            depth = parsed;
        }

        int limit = GRAPH_DEFAULT_LIMIT;
        String rawLimit = request.getParameter("limit");
        if (rawLimit != null && !rawLimit.isEmpty()) {
            Integer parsed = atoiOrNull(rawLimit);
            if (parsed == null || parsed < 1) {
                throw BizException.of(WikiCode.GRAPH_LIMIT_INVALID, 400);
            }
            if (parsed > GRAPH_MAX_LIMIT) {
                parsed = GRAPH_MAX_LIMIT;
            }
            limit = parsed;
        }

        List<String> typesFilter = new ArrayList<>();
        String rawTypes = trimSpace(request.getParameter("types"));
        if (!rawTypes.isEmpty()) {
            for (String t : rawTypes.split(",", -1)) {
                String trimmed = trimSpace(t);
                if (!trimmed.isEmpty()) {
                    typesFilter.add(trimmed);
                }
            }
        }

        WikiGraph.Data graph;
        try {
            graph = wikiService.getGraph(new WikiGraph.Request(kbId, mode, center, depth,
                    typesFilter, limit, null));
        } catch (RuntimeException e) {
            throw internal(e);
        }
        return ResponseEntity.ok(graph);
    }

    /** 统计——读端点（Viewer+ 角色 + KB 读权限）。 */
    @GetMapping("/stats")
    public ResponseEntity<WikiStats> getStats(@PathVariable("kbId") String kbId) {
        kbGuard.requireWikiKB(kbId, false);
        WikiStats stats;
        try {
            stats = wikiService.getStats(IdCodec.required(kbId, "knowledge_base_id"));
        } catch (RuntimeException e) {
            throw internal(e);
        }
        return ResponseEntity.ok(stats);
    }

    /**
     * 检索——读端点（Viewer+ 角色 + KB 读权限）。
     *
     * <p>⚠️ 响应是包着一层 {@code "pages"} 键的对象，<b>不是</b>裸数组（ListIssues 才是裸数组）。</p>
     */
    @GetMapping("/search")
    public ResponseEntity<WikiPageSearchResponse> searchPages(@PathVariable("kbId") String kbId, HttpServletRequest request) {
        kbGuard.requireWikiKB(kbId, false);

        String searchQuery = q(request, "q");
        if (searchQuery.isEmpty()) {
            throw BizException.of(WikiCode.SEARCH_QUERY_REQUIRED, 400);
        }
        int limit = atoi(query(request, "limit", "10"));

        List<WikiPage> pages;
        try {
            pages = wikiService.searchPages(IdCodec.required(kbId, "knowledge_base_id"),
                    searchQuery, limit);
        } catch (RuntimeException e) {
            throw internal(e);
        }
        return ResponseEntity.ok(new WikiPageSearchResponse(pages));
    }
}
