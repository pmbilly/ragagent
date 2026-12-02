package com.ragagent.knowledge.wiki.service.page;

import com.ragagent.knowledge.api.wiki.WikiException;
import com.ragagent.knowledge.wiki.api.WikiIndex;
import com.ragagent.knowledge.wiki.api.WikiIndexEntry;
import com.ragagent.knowledge.wiki.domain.WikiPage;
import com.ragagent.knowledge.wiki.domain.page.WikiPageListRequest;
import com.ragagent.knowledge.wiki.domain.page.WikiPageListResponse;
import com.ragagent.knowledge.wiki.repository.WikiPageRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongFunction;
/**
 * wiki 视图协作者:分页列表、索引视图与统计聚合。
 *
 * <p>显式依赖仓储、索引页查询与 issue 查询的窄能力，以及可选 Provider；不持有页面服务回引。</p>
 */
final class WikiPageViewService {

    private final WikiPageRepository repo;
    private final LongFunction<WikiPage> indexPageLoader;

    WikiPageViewService(WikiPageRepository repo,
                        LongFunction<WikiPage> indexPageLoader) {
        this.repo = repo;
        this.indexPageLoader = indexPageLoader;
    }

    /** 分页列出页面（过滤 / 排序语义见请求对象）。 */
    public WikiPageListResponse listPages(WikiPageListRequest req) {
        WikiPageRepository.PageList result = repo.list(req);
        List<WikiPage> pages = result.pages();
        for (WikiPage page : pages) {
            WikiPageLinkService.stripWikiPageInlineChunkCitations(page);
            DefaultWikiPageService.normalizeWikiHierarchy(page);
        }
        int pageSize = req.getPageSize();
        if (pageSize < 1) {
            pageSize = 20;
        }
        int page = req.getPage();
        if (page < 1) {
            page = 1;
        }
        int totalPages = (int) (result.total() / pageSize);
        if ((int) (result.total() % pageSize) > 0) {
            totalPages++;
        }
        WikiPageListResponse resp = new WikiPageListResponse();
        resp.setPages(pages);
        resp.setTotal(result.total());
        resp.setPage(page);
        resp.setPageSize(pageSize);
        resp.setTotalPages(totalPages);
        return resp;
    }

    /**
     * 结构性索引响应——intro（来自索引行）
     * + 每个 page_type 一个分页窗口。
     *
     * <p>目录不再被物化成多兆的 markdown 字符串；每个类型独立用
     * {@code ListByTypeLight} 分页，读放大是 O(page_size) 而不是 O(KB 总页数)。</p>
     */
    public WikiIndex.Response getIndexView(long kbId, List<String> pageTypes, int limit,
                                           String cursor) {
        WikiPage indexPage;
        try {
            indexPage = indexPageLoader.apply(kbId);
        } catch (RuntimeException e) {
            throw new WikiException("load index page: " + e.getMessage(), e);
        }
        int lim = limit;
        if (lim <= 0) {
            lim = 50;
        }
        if (lim > 200) {
            lim = 200;
        }
        int offset = 0;
        if (cursor != null && !cursor.isEmpty()) {
            int v;
            try {
                v = Integer.parseInt(cursor);
            } catch (NumberFormatException e) {
                throw new WikiException("invalid cursor \"" + cursor + "\"");
            }
            if (v < 0) {
                throw new WikiException("invalid cursor \"" + cursor + "\"");
            }
            offset = v;
        }
        // 调用方不传过滤时默认取全部已知内容类型。请求时传入的未知类型<b>原样透传</b>，
        // 这样将来新增的页面类型一被 LLM 创建就能出现在索引里，无需改 handler。
        List<String> selected = pageTypes;
        if (selected == null || selected.isEmpty()) {
            selected = new ArrayList<>(DefaultWikiPageService.WIKI_INDEX_CONTENT_PAGE_TYPES);
        }
        List<WikiIndex.Group> groups = new ArrayList<>(selected.size());
        for (String pt : selected) {
            WikiPageRepository.LightList listed;
            try {
                listed = repo.listByTypeLight(kbId, pt, lim, offset);
            } catch (RuntimeException e) {
                throw new WikiException("list " + pt + " pages: " + e.getMessage(), e);
            }
            List<WikiIndexEntry> entries = listed.entries();
            for (WikiIndexEntry entry : entries) {
                DefaultWikiPageService.normalizeWikiIndexEntryHierarchy(entry, pt);
            }
            String next = "";
            // 只有返回了完整一页<b>且</b> offset+limit 之后还有行时才给 cursor。
            // 短页、或恰好把余量吃完的一页，都应表达「流结束」。
            if (entries.size() == lim && (long) (offset + entries.size()) < listed.total()) {
                next = Integer.toString(offset + lim);
            }
            WikiIndex.Group group = new WikiIndex.Group();
            group.setType(pt);
            group.setTotal(listed.total());
            group.setItems(entries);
            group.setNextCursor(next);
            groups.add(group);
        }
        // intro 原先存在 indexPage.Summary 上而 indexPage.Content 里是 intro + 目录 markdown。
        // 目录从 wiki_pages 里搬走之后，content 列只剩 intro。为那些改版后还没重新
        // 摄取的 KB 回落到 Summary，保证响应永不为空。
        String intro = indexPage.getContent();
        if (intro.trim().isEmpty()) {
            intro = indexPage.getSummary();
        }
        WikiIndex.Response resp = new WikiIndex.Response();
        resp.setIntro(intro);
        resp.setVersion(indexPage.getVersion());
        resp.setGroups(groups);
        return resp;
    }


}
