package com.ragagent.knowledge.wiki.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.TestSchema;
import com.ragagent.knowledge.wiki.WikiConstants;
import com.ragagent.knowledge.wiki.api.WikiPageNotFoundException;
import com.ragagent.knowledge.wiki.domain.WikiPage;
import com.ragagent.knowledge.wiki.domain.WikiPageIssue;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolder;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotEmptyException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotFoundException;
import com.ragagent.knowledge.wiki.domain.page.WikiPageConflictException;
import com.ragagent.knowledge.wiki.domain.page.WikiPageListRequest;
import com.ragagent.knowledge.wiki.domain.page.WikiPageLite;
import com.ragagent.knowledge.wiki.domain.page.WikiPageRevision;
import com.ragagent.knowledge.wiki.domain.page.WikiRevisionPruneRequest;
import com.ragagent.knowledge.wiki.mapper.WikiPageRevisionMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wiki 页面仓储测试（H2 内存库，见 {@code src/test/resources/application.yml}），
 * 表结构统一由 {@link TestSchema} 建立。
 *
 * <p>JSON 数组列的比较与空判定是方言相关的坑，本文件按 H2 语义写等价断言。</p>
 */
@SpringBootTest
class WikiPageRepositoryTest {

    private static final long TENANT = 1L;

    // 知识库 ID（Long）
    private static final long KB_A = 10001L;
    private static final long KB_C = 10003L;
    private static final long KB_MULTI = 10004L;
    private static final long KB_Q = 10005L;
    private static final long KB_DEFAULT = 10006L;
    private static final long KB_F = 10007L;
    private static final long KB_OTHER = 10008L;
    private static final long KB_EMPTY = 10009L;
    private static final long KB_CAP = 10010L;
    private static final long KB_R = 10011L;
    private static final long KB_LINT = 10012L;
    private static final long KB_ORPHANS = 10013L;
    private static final long KB_STATS = 10014L;
    private static final long KB_SUG = 10015L;
    private static final long KB_TX = 10016L;
    private static final long KB_DUP = 10017L;
    private static final long KB_X = 10018L;
    private static final long KB_PRUNE = 10019L;
    private static final long KB_DEL = 10020L;
    private static final long KB_REV = 10021L;
    private static final long KB_JSON = 10022L;
    private static final long KB_JSON2 = 10023L;
    private static final long KB_SRC = 10024L;
    private static final long KB_SRC2 = 10025L;
    private static final long KB_SUM = 10026L;
    private static final long KB_LITE = 10027L;
    private static final long KB_E = 10028L;
    private static final long KB_N = 10029L;
    private static final long KB_V = 10030L;
    private static final long KB_CLR = 10031L;
    private static final long KB_D = 10032L;
    private static final long KB_S = 10033L;
    private static final long KB_I = 10034L;

    // 文件夹 ID（Long；parentId 0 = 根）
    private static final long F_AI = 70101L;
    private static final long F_PEOPLE = 70102L;
    private static final long F_LLM = 70103L;
    private static final long F_ONE = 70201L;
    private static final long F_TWO = 70202L;
    private static final long F_THREE = 70203L;
    private static final long F_MISSING = 70299L;
    private static final long F_NOPE = 70298L;

    // 游标分页用的确定性页面 ID
    private static final long PAGE_LIVE_A = 80101L;
    private static final long PAGE_ARCHIVED = 80102L;
    private static final long PAGE_LIVE_B = 80103L;
    private static final long PAGE_OTHER = 80104L;

    // 源文档 knowledge ID（Long）
    private static final long DOC_ONE = 501L;
    private static final long DOC_TWO = 502L;
    private static final long DOC_TEN = 510L;
    private static final long SUM_DOC_ONE = 601L;
    private static final long SUM_DOC_TWO = 602L;
    private static final long SUM_DOC_THREE = 603L;
    private static final long SUM_DOC_FOUR = 604L;
    private static final long SUM_DOC_UNKNOWN = 699L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private WikiPageRepository repo;

    @Autowired
    private WikiFolderRepository folderRepo;
    @Autowired
    private WikiPageRevisionMapper revisionMapper;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    // ──────────────────────────── 测试夹具 ────────────────────────────

    /** 夹具：title 取 slug 的最后一段，wiki_path = pageType/title */
    private static WikiPage makeWikiPage(long kbId, String slug, String pageType, String status) {
        String title = slug;
        int idx = slug.lastIndexOf('/');
        if (idx >= 0) {
            title = slug.substring(idx + 1);
        }
        WikiPage page = new WikiPage();
        page.setId(IdWorker.getId());
        page.setTenantId(TENANT);
        page.setKnowledgeBaseId(kbId);
        page.setSlug(slug);
        page.setTitle(title);
        page.setPageType(pageType);
        page.setStatus(status);
        page.setContent("body of " + slug);
        page.setSummary("summary of " + slug);
        page.setWikiPath(pageType + "/" + title);
        page.setVersion(1);
        return page;
    }

    private static WikiPage makeCategorizedWikiPage(long kbId, String slug, String pageType,
                                                   String status, String... categoryPath) {
        WikiPage page = makeWikiPage(kbId, slug, pageType, status);
        page.setCategoryPath(List.of(categoryPath));
        if (categoryPath.length > 0) {
            page.setWikiPath(pageType + "/" + String.join("/", categoryPath) + "/" + page.getTitle());
            page.setDepth(categoryPath.length);
        }
        return page;
    }

    private static WikiRevisionPruneRequest pruneRequest(long pageId, int keepFromVersion,
                                                         int hardKeepFromVersion) {
        return new WikiRevisionPruneRequest(Long.toString(pageId), keepFromVersion,
                WikiConstants.PRUNABLE_EDIT_SOURCES, hardKeepFromVersion);
    }

    /** 修订行夹具 */
    private static WikiPageRevision makeWikiRevision(WikiPage page, int version, String editSource) {
        WikiPageRevision rev = new WikiPageRevision();
        rev.setId(IdWorker.getId());
        rev.setTenantId(page.getTenantId());
        rev.setKnowledgeBaseId(page.getKnowledgeBaseId());
        rev.setPageId(page.getId());
        rev.setSlug(page.getSlug());
        rev.setVersion(version);
        rev.setTitle(page.getTitle());
        rev.setPageType(page.getPageType());
        rev.setStatus(page.getStatus());
        rev.setContent("content of v" + version);
        rev.setEditSource(editSource);
        rev.setEditedAt(java.time.OffsetDateTime.now());
        rev.setCreatedAt(java.time.OffsetDateTime.now());
        return rev;
    }

    private long countWikiRevisions(long pageId) {
        Long n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM wiki_page_revisions WHERE page_id = ?", Long.class, pageId);
        return n == null ? 0 : n;
    }

    // ──────────────────────────── 列表排序 / 过滤 ────────────────────────────

    /**
     * 侧边栏是 IDE 式树，
     * 分页发生在仓储层，数据库必须把带 category_path 的页面排在散落的根页面之前，
     * 否则前端根本不知道后面几页里藏着目录。
     */
    @Test
    void listWikiPathSortReturnsCategorizedPagesFirst() {
        repo.create(makeWikiPage(KB_A, "entity/000-root", "entity", "published"));
        repo.create(makeCategorizedWikiPage(KB_A, "entity/999-child", "entity", "published", "zzz-folder"));
        repo.create(makeWikiPage(KB_A, "entity/001-root", "entity", "published"));

        WikiPageListRequest req = new WikiPageListRequest();
        req.setKnowledgeBaseId(KB_A);
        req.setPageType("entity");
        req.setPage(1);
        req.setPageSize(10);
        req.setSortBy("wiki_path");
        req.setSortOrder("asc");

        WikiPageRepository.PageList got = repo.list(req);
        assertThat(got.total()).isEqualTo(3);
        assertThat(got.pages()).hasSize(3);
        assertThat(got.pages().get(0).getSlug()).isEqualTo("entity/999-child");
        assertThat(got.pages().get(1).getSlug()).isEqualTo("entity/000-root");
        assertThat(got.pages().get(2).getSlug()).isEqualTo("entity/001-root");
    }

    /**
     * 侧边栏用 category_path +
     * category_depth 加载某个目录的页面；
     * H2 分支要处理的是「jsonb 文本带 `", "` 分隔符」的问题（PG 的 jsonb 渲染会插入空格，
     * Jackson 写的是紧凑形式）。
     */
    @Test
    void listCategoryPathFilterMatches() {
        repo.create(makeCategorizedWikiPage(KB_C, "entity/in-ai", "entity", "published", "AI"));
        repo.create(makeCategorizedWikiPage(KB_C, "entity/in-ai-llm", "entity", "published", "AI", "LLM"));
        repo.create(makeCategorizedWikiPage(KB_C, "entity/in-people", "entity", "published", "人物"));
        repo.create(makeWikiPage(KB_C, "entity/root", "entity", "published"));

        WikiPageListRequest req = new WikiPageListRequest();
        req.setKnowledgeBaseId(KB_C);
        req.setPageType("entity");
        req.setCategoryPath(List.of("AI"));
        req.setCategoryDepth(1);
        req.setPage(1);
        req.setPageSize(10);

        WikiPageRepository.PageList got = repo.list(req);
        assertThat(got.total()).isEqualTo(1);
        assertThat(got.pages()).extracting(WikiPage::getSlug).containsExactly("entity/in-ai");

        WikiPageListRequest req2 = new WikiPageListRequest();
        req2.setKnowledgeBaseId(KB_C);
        req2.setPageType("entity");
        req2.setCategoryPath(List.of("人物"));
        req2.setPage(1);
        req2.setPageSize(10);
        WikiPageRepository.PageList got2 = repo.list(req2);
        assertThat(got2.total()).isEqualTo(1);
        assertThat(got2.pages()).extracting(WikiPage::getSlug).containsExactly("entity/in-people");

        // 只按深度过滤：depth=2 只有 entity/in-ai-llm
        WikiPageListRequest req3 = new WikiPageListRequest();
        req3.setKnowledgeBaseId(KB_C);
        req3.setPageType("entity");
        req3.setCategoryDepth(2);
        req3.setPage(1);
        req3.setPageSize(10);
        assertThat(repo.list(req3).pages()).extracting(WikiPage::getSlug)
                .containsExactly("entity/in-ai-llm");

        // folder_id 指针语义：null = 不过滤，0 = 根
        WikiPageListRequest req4 = new WikiPageListRequest();
        req4.setKnowledgeBaseId(KB_C);
        req4.setPageType("entity");
        req4.setFolderId(0L);
        req4.setPage(1);
        req4.setPageSize(10);
        assertThat(repo.list(req4).total()).isEqualTo(4);
    }

    /** 多类型过滤（"entity,concept"）走 SplitWikiPageTypes → IN */
    @Test
    void listSupportsCommaSeparatedPageTypes() {
        repo.create(makeWikiPage(KB_MULTI, "entity/a", "entity", "published"));
        repo.create(makeWikiPage(KB_MULTI, "concept/b", "concept", "published"));
        repo.create(makeWikiPage(KB_MULTI, "summary/c", "summary", "published"));

        WikiPageListRequest req = new WikiPageListRequest();
        req.setKnowledgeBaseId(KB_MULTI);
        req.setPageType("entity,concept");
        req.setPageSize(10);
        assertThat(repo.list(req).total()).isEqualTo(2);
    }

    /**
     * List 的 {@code query} 过滤。非 PG 方言走 LIKE 近似分支（H2 测试库即如此）；
     * PG 分支的 {@code to_tsvector @@ plainto_tsquery + ILIKE} 已在真 PG 上用
     * EXPLAIN 校验过语法与类型解析。
     */
    @Test
    void listQueryFilterMatchesTitleContentAndAliases() {
        WikiPage byTitle = makeWikiPage(KB_Q, "entity/t", "entity", "published");
        byTitle.setTitle("RAG 入门");
        byTitle.setContent("body");
        repo.create(byTitle);

        WikiPage byContent = makeWikiPage(KB_Q, "entity/c", "entity", "published");
        byContent.setTitle("Other");
        byContent.setContent("about RAG pipelines");
        repo.create(byContent);

        WikiPage byAlias = makeWikiPage(KB_Q, "entity/a", "entity", "published");
        byAlias.setTitle("Zzz");
        byAlias.setContent("nothing");
        byAlias.setAliases(List.of("RAG"));
        repo.create(byAlias);

        repo.create(makeWikiPage(KB_Q, "entity/none", "entity", "published"));

        WikiPageListRequest req = new WikiPageListRequest();
        req.setKnowledgeBaseId(KB_Q);
        req.setQuery("RAG");
        req.setPageSize(10);
        assertThat(repo.list(req).total()).isEqualTo(3);
        assertThat(repo.list(req).pages()).extracting(WikiPage::getSlug)
                .containsExactlyInAnyOrder("entity/t", "entity/c", "entity/a");

        // status 过滤与 query 叠加
        WikiPageListRequest req2 = new WikiPageListRequest();
        req2.setKnowledgeBaseId(KB_Q);
        req2.setQuery("RAG");
        req2.setStatus("archived");
        req2.setPageSize(10);
        assertThat(repo.list(req2).total()).isZero();
    }

    /** 默认排序是 updated_at DESC，默认分页 20 */
    @Test
    void listDefaultsToUpdatedAtDescAndPageSize20() {
        for (int i = 0; i < 25; i++) {
            repo.create(makeWikiPage(KB_DEFAULT, "entity/p" + i, "entity", "published"));
        }
        WikiPageListRequest req = new WikiPageListRequest();
        req.setKnowledgeBaseId(KB_DEFAULT);
        assertThat(repo.list(req).total()).isEqualTo(25);
        assertThat(repo.list(req).pages()).hasSize(20);
    }

    // ──────────────────────────── 文件夹树 ────────────────────────────

    /**
     * 子目录按 sort_order/name 排序、
     * 按名查找、目录下页面计数、ListDistinctCategoryPaths 反映文件夹路径。
     */
    @Test
    void folderTreeCrudAndChildListing() {
        folderRepo.createFolder(mkFolder(F_AI, 0L, "AI", "AI", 1));
        folderRepo.createFolder(mkFolder(F_PEOPLE, 0L, "人物", "人物", 1));
        folderRepo.createFolder(mkFolder(F_LLM, F_AI, "LLM", "AI/LLM", 2));

        List<WikiFolder> roots = folderRepo.listChildFolders(KB_F, WikiConstants.FOLDER_ROOT_ID);
        assertThat(roots).hasSize(2);

        WikiFolder child = folderRepo.getChildFolderByName(KB_F, F_AI, "LLM");
        assertThat(child.getId()).isEqualTo(F_LLM);

        assertThatThrownBy(() -> folderRepo.getChildFolderByName(KB_F, F_AI, "Nope"))
                .isInstanceOf(WikiFolderNotFoundException.class);

        // 归档页不计入
        WikiPage pAI = makeCategorizedWikiPage(KB_F, "entity/a1", "entity", "published", "AI");
        pAI.setFolderId(F_AI);
        WikiPage pLLM = makeCategorizedWikiPage(KB_F, "entity/a2", "entity", "published", "AI", "LLM");
        pLLM.setFolderId(F_LLM);
        WikiPage pArch = makeCategorizedWikiPage(KB_F, "entity/a3", "entity", "archived", "AI");
        pArch.setFolderId(F_AI);
        repo.create(pAI);
        repo.create(pLLM);
        repo.create(pArch);

        assertThat(folderRepo.countPagesInFolder(KB_F, F_AI)).isEqualTo(1);

        Map<Long, Long> byFolder = folderRepo.countPagesByFolder(KB_F, List.of());
        assertThat(byFolder).containsEntry(F_AI, 1L).containsEntry(F_LLM, 1L);

        List<List<String>> paths = folderRepo.listDistinctCategoryPaths(KB_F, 100);
        assertThat(paths).contains(List.of("AI"), List.of("AI", "LLM"), List.of("人物"));

        List<WikiPage> pages = folderRepo.listPagesByFolderIDs(KB_F, List.of(F_AI, F_LLM));
        assertThat(pages).hasSize(3);

        // 仓储层原子复查空判：并发移动/建子目录不能钻到 service 检查与软删之间
        assertThatThrownBy(() -> folderRepo.deleteFolder(KB_F, F_AI))
                .isInstanceOf(WikiFolderNotEmptyException.class);
        folderRepo.deleteFolder(KB_F, F_PEOPLE);
        assertThatThrownBy(() -> folderRepo.getFolderById(KB_F, F_PEOPLE))
                .isInstanceOf(WikiFolderNotFoundException.class);
        assertThatThrownBy(() -> folderRepo.deleteFolder(KB_F, F_NOPE))
                .isInstanceOf(WikiFolderNotFoundException.class);
    }

    private static WikiFolder mkFolder(long id, long parentId, String name, String path, int depth) {
        WikiFolder f = new WikiFolder();
        f.setId(id);
        f.setTenantId(TENANT);
        f.setKnowledgeBaseId(KB_F);
        f.setParentId(parentId);
        f.setName(name);
        f.setPath(path);
        f.setDepth(depth);
        return f;
    }

    /** 文件夹更新（重命名/搬父）与 ListAllFolders 的 depth/path 排序 */
    @Test
    void folderUpdateAndFullListOrdering() {
        folderRepo.createFolder(mkFolder(F_ONE, 0L, "AI", "AI", 1));
        folderRepo.createFolder(mkFolder(F_TWO, F_ONE, "LLM", "AI/LLM", 2));
        folderRepo.createFolder(mkFolder(F_THREE, 0L, "Ops", "Ops", 1));

        List<WikiFolder> all = folderRepo.listAllFolders(KB_F);
        assertThat(all).extracting(WikiFolder::getPath).containsExactly("AI", "Ops", "AI/LLM");

        WikiFolder f2 = folderRepo.getFolderById(KB_F, F_TWO);
        f2.setName("LLM 应用");
        f2.setPath("AI/LLM 应用");
        folderRepo.updateFolder(f2);
        assertThat(folderRepo.getFolderById(KB_F, F_TWO).getName()).isEqualTo("LLM 应用");

        WikiFolder stale = mkFolder(F_MISSING, 0L, "x", "x", 1);
        assertThatThrownBy(() -> folderRepo.updateFolder(stale))
                .isInstanceOf(WikiFolderNotFoundException.class);
    }

    // ──────────────────────────── 索引瘦投影 / 分页 ────────────────────────────

    /**
     * 索引视图只取 slug/title/summary 等窄列并尊重归档过滤——这正是把该方法
     * 从 ListByType 拆出来的全部意义：索引读取不该为 TEXT 正文付传输代价。
     */
    @Test
    void listByTypeLightProjectsNarrowColumnsAndExcludesArchived() {
        repo.create(makeWikiPage(KB_A, "entity/alpha", "entity", "published"));
        repo.create(makeWikiPage(KB_A, "entity/beta", "entity", "draft"));
        repo.create(makeWikiPage(KB_A, "entity/gamma", "entity", "archived"));
        repo.create(makeWikiPage(KB_A, "concept/delta", "concept", "published"));
        repo.create(makeWikiPage(KB_OTHER, "entity/leaked", "entity", "published"));

        WikiPageRepository.LightList got = repo.listByTypeLight(KB_A, "entity", 50, 0);
        assertThat(got.total()).isEqualTo(2);
        assertThat(got.entries()).hasSize(2);
        assertThat(got.entries().get(0).getSlug()).isEqualTo("entity/alpha");
        assertThat(got.entries().get(0).getTitle()).isEqualTo("alpha");
        assertThat(got.entries().get(0).getSummary()).isEqualTo("summary of entity/alpha");
        assertThat(got.entries().get(1).getSlug()).isEqualTo("entity/beta");
    }

    /** total 跨页稳定 */
    @Test
    void listByTypeLightPagination() {
        for (String s : List.of("entity/a", "entity/b", "entity/c", "entity/d", "entity/e")) {
            repo.create(makeWikiPage(KB_A, s, "entity", "published"));
        }

        WikiPageRepository.LightList page1 = repo.listByTypeLight(KB_A, "entity", 2, 0);
        assertThat(page1.total()).isEqualTo(5);
        assertThat(page1.entries()).extracting("slug").containsExactly("entity/a", "entity/b");

        WikiPageRepository.LightList page2 = repo.listByTypeLight(KB_A, "entity", 2, 2);
        assertThat(page2.total()).isEqualTo(5);
        assertThat(page2.entries()).extracting("slug").containsExactly("entity/c", "entity/d");

        WikiPageRepository.LightList page3 = repo.listByTypeLight(KB_A, "entity", 2, 4);
        assertThat(page3.total()).isEqualTo(5);
        assertThat(page3.entries()).extracting("slug").containsExactly("entity/e");

        // 越界 offset 返回空列表而不是错误——handler 靠这个短路分页尾部
        WikiPageRepository.LightList page4 = repo.listByTypeLight(KB_A, "entity", 2, 10);
        assertThat(page4.total()).isEqualTo(5);
        assertThat(page4.entries()).isEmpty();
    }

    /** count 为 0 时不浪费一次 SELECT */
    @Test
    void listByTypeLightEmptyTypeReturnsZero() {
        WikiPageRepository.LightList got = repo.listByTypeLight(KB_EMPTY, "synthesis", 50, 0);
        assertThat(got.total()).isZero();
        assertThat(got.entries()).isEmpty();
    }

    /** limit 夹在 [1, 200]，0 回落到 50 */
    @Test
    void listByTypeLightClampsLimit() {
        for (int i = 0; i < 250; i++) {
            String slug = "entity/bulk-" + (char) ('a' + (i / 26) % 26) + (char) ('a' + i % 26);
            repo.create(makeWikiPage(KB_CAP, slug, "entity", "published"));
        }
        assertThat(repo.listByTypeLight(KB_CAP, "entity", 0, 0).entries()).hasSize(50);
        assertThat(repo.listByTypeLight(KB_CAP, "entity", 5000, 0).entries()).hasSizeLessThanOrEqualTo(200);
    }

    /** 最近更新的 N 条瘦投影，排除归档 */
    @Test
    void listByTypeRecentExcludesArchived() {
        repo.create(makeWikiPage(KB_R, "summary/a", "summary", "published"));
        repo.create(makeWikiPage(KB_R, "summary/b", "summary", "archived"));
        repo.create(makeWikiPage(KB_R, "entity/c", "entity", "published"));

        assertThat(repo.listByTypeRecent(KB_R, "summary", 10))
                .extracting("slug").containsExactly("summary/a");
    }

    /** 游标分页排除归档页 */
    @Test
    void listPagesCursorExcludesArchivedPages() {
        WikiPage a = makeWikiPage(KB_LINT, "concept/live-a", "concept", "published");
        a.setId(PAGE_LIVE_A);
        WikiPage archived = makeWikiPage(KB_LINT, "concept/archived", "concept", "archived");
        archived.setId(PAGE_ARCHIVED);
        WikiPage b = makeWikiPage(KB_LINT, "concept/live-b", "concept", "draft");
        b.setId(PAGE_LIVE_B);
        WikiPage other = makeWikiPage(KB_OTHER, "concept/other-kb", "concept", "published");
        other.setId(PAGE_OTHER);
        for (WikiPage p : List.of(a, archived, b, other)) {
            repo.create(p);
        }

        WikiPageRepository.CursorPage first = repo.listPagesCursor(KB_LINT, null, 1);
        assertThat(first.pages()).hasSize(1);
        assertThat(first.pages().get(0).getSlug()).isEqualTo("concept/live-a");
        assertThat(first.nextCursor()).isEqualTo(Long.toString(PAGE_LIVE_A));

        WikiPageRepository.CursorPage second =
                repo.listPagesCursor(KB_LINT, Long.parseLong(first.nextCursor()), 1);
        assertThat(second.pages()).hasSize(1);
        assertThat(second.pages().get(0).getSlug()).isEqualTo("concept/live-b");
        assertThat(second.nextCursor()).isEqualTo(Long.toString(PAGE_LIVE_B));

        WikiPageRepository.CursorPage third =
                repo.listPagesCursor(KB_LINT, Long.parseLong(second.nextCursor()), 1);
        assertThat(third.pages()).isEmpty();
        assertThat(third.nextCursor()).isEmpty();
    }

    // ──────────────────────────── 统计 ────────────────────────────

    /** in_links 为空的页面计入 orphan 数（H2 语义） */
    @Test
    void countOrphansCountsEmptyInLinks() {
        WikiPage orphan = makeWikiPage(KB_ORPHANS, "entity/orphan", "entity", "published");
        orphan.setInLinks(List.of());
        WikiPage linked = makeWikiPage(KB_ORPHANS, "entity/linked", "entity", "published");
        linked.setInLinks(List.of("entity/source"));
        WikiPage index = makeWikiPage(KB_ORPHANS, "index", "index", "published");
        index.setInLinks(List.of());
        WikiPage otherKb = makeWikiPage(KB_OTHER, "entity/other", "entity", "published");
        otherKb.setInLinks(List.of());
        for (WikiPage p : List.of(orphan, linked, index, otherKb)) {
            repo.create(p);
        }

        assertThat(repo.countOrphans(KB_ORPHANS)).isEqualTo(1);
    }

    /** 统计查询排除归档页 */
    @Test
    void wikiStatsQueriesExcludeArchivedPages() {
        WikiPage live = makeWikiPage(KB_STATS, "entity/live", "entity", "published");
        live.setInLinks(List.of("index"));
        live.setOutLinks(List.of("concept/live-target"));
        WikiPage archived = makeWikiPage(KB_STATS, "entity/archived", "entity", "archived");
        archived.setInLinks(List.of());
        archived.setOutLinks(List.of("concept/archived-target"));
        WikiPage index = makeWikiPage(KB_STATS, "index", "index", "published");
        index.setInLinks(List.of());
        WikiPage otherKb = makeWikiPage(KB_OTHER, "entity/other", "entity", "published");
        for (WikiPage p : List.of(live, archived, index, otherKb)) {
            repo.create(p);
        }

        Map<String, Long> counts = repo.countByType(KB_STATS);
        assertThat(counts).containsEntry("entity", 1L).containsEntry("index", 1L);
        assertThat(repo.countOrphans(KB_STATS)).isZero();

        List<WikiPage> pages = repo.listAll(KB_STATS);
        assertThat(pages).hasSize(2);
        for (WikiPage p : pages) {
            assertThat(p.getStatus()).isNotEqualTo("archived");
            assertThat(p.getKnowledgeBaseId()).isEqualTo(KB_STATS);
        }
    }

    /** 排除 index 与归档，只取 published 且 title 非空 */
    @Test
    void listRecentForSuggestionsExcludesIndexAndArchived() {
        repo.create(makeWikiPage(KB_SUG, "entity/live", "entity", "published"));
        repo.create(makeWikiPage(KB_SUG, "index", "index", "published"));
        repo.create(makeWikiPage(KB_SUG, "entity/arch", "entity", "archived"));
        WikiPage draft = makeWikiPage(KB_SUG, "entity/draft", "entity", "draft");
        repo.create(draft);

        assertThat(repo.listRecentForSuggestions(1L, List.of(KB_SUG), 10))
                .extracting(WikiPage::getSlug).containsExactly("entity/live");
        assertThat(repo.listRecentForSuggestions(1L, List.of(), 10)).isEmpty();
        assertThat(repo.listRecentForSuggestions(1L, List.of(KB_SUG), 0)).isEmpty();
    }

    // ──────────────────────────── 修订历史 ────────────────────────────

    /**
     * 版本冲突下被拒绝的写入既不能留下涨过的版本号，也不能留下快照——否则历史里会出现
     * 一个"仍然是当前版本"的条目，而且无法回滚。
     */
    @Test
    void updateWithRevisionRollsBackSnapshotOnVersionConflict() {
        WikiPage page = makeWikiPage(KB_TX, "concept/tx", "concept", "published");
        repo.create(page);

        // 模拟"从陈旧读出发的写者"：它以为还是 v1，而行已经走到 v7
        jdbc.update("UPDATE wiki_pages SET version = 7 WHERE id = ?", page.getId());

        WikiPage stale = copyOf(page);
        stale.setVersion(1);
        stale.setContent("loser body");

        assertThatThrownBy(() -> repo.updateWithRevision(stale,
                makeWikiRevision(page, 1, WikiConstants.EDIT_SOURCE_USER)))
                .isInstanceOf(WikiPageConflictException.class);

        assertThat(stale.getVersion()).as("被拒绝的写入不得留下涨过的版本号").isEqualTo(1);
        assertThat(countWikiRevisions(page.getId()))
                .as("快照必须随失败的更新一起回滚，否则历史会列出一个仍是当前版本的条目")
                .isZero();
    }

    /** 并发写者的同版本快照不得报错 */
    @Test
    void updateWithRevisionIgnoresDuplicateSnapshot() {
        WikiPage page = makeWikiPage(KB_DUP, "concept/dup", "concept", "published");
        repo.create(page);

        repo.updateWithRevision(page, makeWikiRevision(page, 1, WikiConstants.EDIT_SOURCE_USER));
        assertThat(page.getVersion()).isEqualTo(2);

        WikiPage again = copyOf(page);
        again.setVersion(2);
        repo.updateWithRevision(again, makeWikiRevision(page, 1, WikiConstants.EDIT_SOURCE_USER));
        assertThat(countWikiRevisions(page.getId())).isEqualTo(1);
    }

    /** 页面不存在时是 NotFound 而不是 Conflict */
    @Test
    void updateThrowsNotFoundForMissingPage() {
        WikiPage page = makeWikiPage(KB_X, "concept/missing", "concept", "published");
        assertThatThrownBy(() -> repo.update(page)).isInstanceOf(WikiPageNotFoundException.class);
    }

    /**
     * v1 是被人埋在一长串管道重写底下的人工编辑——软上限只能删可剪枝来源的快照，
     * 人工/agent 的版本要一直留到硬上限。
     */
    @Test
    void pruneRevisionsKeepsHumanEditsUntilHardCap() {
        WikiPage page = makeWikiPage(KB_PRUNE, "concept/prune", "concept", "published");
        repo.create(page);

        revisionMapper.insert(makeWikiRevision(page, 1, WikiConstants.EDIT_SOURCE_USER));
        revisionMapper.insert(makeWikiRevision(page, 2, WikiConstants.EDIT_SOURCE_AGENT));
        for (int v = 3; v <= 120; v++) {
            revisionMapper.insert(makeWikiRevision(page, v, WikiConstants.EDIT_SOURCE_PIPELINE));
        }

        // 软上限：v71 以下的管道快照被删，两版有作者的留下
        repo.pruneRevisions(pruneRequest(page.getId(),
                121 - WikiConstants.MAX_REVISIONS_PER_PAGE, 0));
        for (int v : List.of(1, 2)) {
            assertThat(repo.getRevision(page.getKnowledgeBaseId(), page.getId(), v))
                    .as("人工/agent 写的 v%d 必须挺过管道churn", v)
                    .isNotNull();
        }
        assertThatThrownBy(() ->
                repo.getRevision(page.getKnowledgeBaseId(), page.getId(), 3))
                .isInstanceOf(WikiPageNotFoundException.class);
        assertThat(countWikiRevisions(page.getId()))
                .isEqualTo(WikiConstants.MAX_REVISIONS_PER_PAGE + 2);

        // 硬上限无视作者
        repo.pruneRevisions(pruneRequest(page.getId(),
                121 - WikiConstants.MAX_REVISIONS_PER_PAGE, 100));
        assertThatThrownBy(() ->
                repo.getRevision(page.getKnowledgeBaseId(), page.getId(), 1))
                .isInstanceOf(WikiPageNotFoundException.class);
        assertThat(countWikiRevisions(page.getId())).isEqualTo(21);
    }

    /** 按 page 删修订只影响该页（含空 id 护栏） */
    @Test
    void deleteRevisionsByPageOnlyTouchesThatPage() {
        WikiPage victim = makeWikiPage(KB_DEL, "concept/victim", "concept", "published");
        WikiPage bystander = makeWikiPage(KB_DEL, "concept/bystander", "concept", "published");
        repo.create(victim);
        repo.create(bystander);
        revisionMapper.insert(makeWikiRevision(victim, 1, WikiConstants.EDIT_SOURCE_USER));
        revisionMapper.insert(makeWikiRevision(bystander, 1, WikiConstants.EDIT_SOURCE_USER));

        repo.deleteRevisionsByPage(victim.getId());
        assertThat(countWikiRevisions(victim.getId())).isZero();
        assertThat(countWikiRevisions(bystander.getId())).isEqualTo(1);

        // null id 绝不能变成全表删除
        repo.deleteRevisionsByPage((Long) null);
        assertThat(countWikiRevisions(bystander.getId())).isEqualTo(1);
    }

    /** ListRevisions 最新在前、省略 content、附总数 */
    @Test
    void listRevisionsOmitsContentAndCountsTotal() {
        WikiPage page = makeWikiPage(KB_REV, "concept/r", "concept", "published");
        repo.create(page);
        for (int v = 1; v <= 3; v++) {
            WikiPageRevision rev = makeWikiRevision(page, v, WikiConstants.EDIT_SOURCE_PIPELINE);
            rev.setContent("full content of v" + v);
            revisionMapper.insert(rev);
        }

        WikiPageRepository.RevisionList got = repo.listRevisions(KB_REV, page.getId(), 2, 0);
        assertThat(got.total()).isEqualTo(3);
        assertThat(got.revisions()).extracting(WikiPageRevision::getVersion).containsExactly(3, 2);
        assertThat(got.revisions()).allSatisfy(r -> assertThat(r.getContent()).isEmpty());

        // GetRevision 带 content
        assertThat(repo.getRevision(KB_REV, page.getId(), 1).getContent())
                .isEqualTo("full content of v1");
    }

    // ──────────────────────────── jsonb 列往返 ────────────────────────────

    /**
     * 字符串数组列的真实 JDBC 往返：覆盖 TypeHandler 的写入与读回，
     * 包括 aliases / category_path / 各种 links。
     */
    @Test
    void jsonbListColumnsRoundTrip() {
        WikiPage page = makeWikiPage(KB_JSON, "entity/json", "entity", "published");
        page.setAliases(List.of("别名A", "Alias \"B\"", "100%_raw"));
        page.setCategoryPath(List.of("AI", "LLM 应用"));
        page.setSourceRefs(List.of(DOC_ONE + "|手册", Long.toString(DOC_TWO)));
        page.setChunkRefs(List.of("chunk-1"));
        page.setInLinks(List.of("index"));
        page.setOutLinks(List.of("concept/c", "entity/e"));
        page.setDepth(2);
        page.setPageMetadata(null);
        repo.create(page);

        WikiPage got = repo.getBySlug(KB_JSON, "entity/json");
        assertThat(got.getAliases()).containsExactly("别名A", "Alias \"B\"", "100%_raw");
        assertThat(got.getCategoryPath()).containsExactly("AI", "LLM 应用");
        assertThat(got.getSourceRefs())
                .containsExactly(DOC_ONE + "|手册", Long.toString(DOC_TWO));
        assertThat(got.getChunkRefs()).containsExactly("chunk-1");
        assertThat(got.getInLinks()).containsExactly("index");
        assertThat(got.getOutLinks()).containsExactly("concept/c", "entity/e");
        assertThat(got.getDepth()).isEqualTo(2);
        // page_metadata 未赋值 → 写入 SQL NULL（insertStrategy=ALWAYS），读回 null。
        // 契约依据：该键输出 "page_metadata":null（不是 {}）——
        // 尽管列默认值是 '{}'，未赋值的写入会显式写 NULL 覆盖它。
        assertThat(got.getPageMetadata()).isNull();
    }

    /** 未设置的可选 jsonb 列读回空列表（不是 null） */
    @Test
    void unsetJsonbColumnsReadBackAsEmptyLists() {
        WikiPage page = makeWikiPage(KB_JSON2, "entity/bare", "entity", "published");
        repo.create(page);
        WikiPage got = repo.getBySlug(KB_JSON2, "entity/bare");
        assertThat(got.getAliases()).isEmpty();
        assertThat(got.getSourceRefs()).isEmpty();
        assertThat(got.getInLinks()).isEmpty();
        assertThat(got.getCategoryPath()).isEmpty();
        assertThat(got.getParentSlug()).isEmpty();
        assertThat(got.getFolderId()).isZero();
        assertThat(got.getLastEditSource()).isEmpty();
    }

    // ──────────────────────────── source_refs 溯源 ────────────────────────────

    /** 两种存储形态（"id" 与 "id|title"）都要命中；无关 id 不得命中 */
    @Test
    void listBySourceRefMatchesBothStorageFormsWithFallbackBranch() {
        // 非 PG 方言走 LIKE 分支（H2 测试库即如此）；这也顺带覆盖了该分支的等价性
        WikiPage bare = makeWikiPage(KB_SRC, "entity/bare", "entity", "published");
        bare.setSourceRefs(List.of(Long.toString(DOC_ONE)));
        WikiPage legacy = makeWikiPage(KB_SRC, "entity/legacy", "entity", "published");
        legacy.setSourceRefs(List.of(DOC_ONE + "|排班手册"));
        WikiPage other = makeWikiPage(KB_SRC, "entity/other", "entity", "published");
        other.setSourceRefs(List.of(Long.toString(DOC_TEN), Long.toString(DOC_TWO)));
        WikiPage otherKb = makeWikiPage(KB_SRC2, "entity/x", "entity", "published");
        otherKb.setSourceRefs(List.of(Long.toString(DOC_ONE)));
        for (WikiPage p : List.of(bare, legacy, other, otherKb)) {
            repo.create(p);
        }

        assertThat(repo.listBySourceRef(KB_SRC, DOC_ONE))
                .extracting(WikiPage::getSlug)
                .containsExactlyInAnyOrder("entity/bare", "entity/legacy");
        assertThat(repo.listSlugsBySourceRef(KB_SRC, DOC_ONE))
                .containsExactlyInAnyOrder("entity/bare", "entity/legacy");
        assertThat(repo.listBySourceRef(KB_SRC, DOC_TEN))
                .extracting(WikiPage::getSlug).containsExactly("entity/other");
    }

    /**
     * 按"撰写摘要的 knowledge id"取正文，
     * 只认 summary 类型、排除归档，并兼容 "id|title" 旧形态。
     */
    @Test
    void listSummariesByKnowledgeIDsKeysByAuthoringDoc() {
        WikiPage s1 = makeWikiPage(KB_SUM, "summary/doc1", "summary", "published");
        s1.setSourceRefs(List.of(SUM_DOC_ONE + "|手册"));
        s1.setContent("summary body 1");
        WikiPage s2 = makeWikiPage(KB_SUM, "summary/doc2", "summary", "published");
        s2.setSourceRefs(List.of(Long.toString(SUM_DOC_TWO)));
        s2.setContent("summary body 2");
        WikiPage archived = makeWikiPage(KB_SUM, "summary/doc3", "summary", "archived");
        archived.setSourceRefs(List.of(Long.toString(SUM_DOC_THREE)));
        archived.setContent("summary body 3");
        WikiPage notSummary = makeWikiPage(KB_SUM, "entity/doc4", "entity", "published");
        notSummary.setSourceRefs(List.of(Long.toString(SUM_DOC_FOUR)));
        notSummary.setContent("entity body");
        for (WikiPage p : List.of(s1, s2, archived, notSummary)) {
            repo.create(p);
        }

        Map<String, String> got = repo.listSummariesByKnowledgeIDs(KB_SUM,
                List.of(SUM_DOC_ONE, SUM_DOC_TWO, SUM_DOC_THREE, SUM_DOC_FOUR,
                        SUM_DOC_UNKNOWN));
        assertThat(got).containsEntry(Long.toString(SUM_DOC_ONE), "summary body 1")
                .containsEntry(Long.toString(SUM_DOC_TWO), "summary body 2");
        assertThat(got).doesNotContainKeys(Long.toString(SUM_DOC_THREE),
                Long.toString(SUM_DOC_FOUR), Long.toString(SUM_DOC_UNKNOWN));
        assertThat(repo.listSummariesByKnowledgeIDs(KB_SUM, List.of())).isEmpty();
    }

    /** ListBySlugs：一次 IN 查询拿瘦投影，缺失的 slug 静默丢弃 */
    @Test
    void listBySlugsReturnsLightProjectionAndDropsMissing() {
        WikiPage a = makeWikiPage(KB_LITE, "entity/a", "entity", "published");
        a.setAliases(List.of("A 别名"));
        a.setOutLinks(List.of("concept/c"));
        repo.create(a);
        repo.create(makeWikiPage(KB_LITE, "entity/b", "entity", "draft"));

        Map<String, WikiPageLite> got =
                repo.listBySlugs(KB_LITE, List.of("entity/a", "entity/missing"));
        assertThat(got).containsOnlyKeys("entity/a");
        assertThat(got.get("entity/a").getAliases()).containsExactly("A 别名");
        assertThat(got.get("entity/a").getOutLinks()).containsExactly("concept/c");
        assertThat(got.get("entity/a").getStatus()).isEqualTo("published");

        assertThat(repo.listBySlugs(KB_LITE, List.of())).isEmpty();
        assertThat(repo.listBySlugs(KB_LITE, null)).isEmpty();
    }

    /** ExistsSlugs / ListAllSlugs：归档视为"已消失" */
    @Test
    void existsSlugsAndListAllSlugsTreatArchivedAsGone() {
        repo.create(makeWikiPage(KB_E, "entity/live", "entity", "published"));
        repo.create(makeWikiPage(KB_E, "entity/draft", "entity", "draft"));
        repo.create(makeWikiPage(KB_E, "entity/arch", "entity", "archived"));

        Map<String, Boolean> exists = repo.existsSlugs(KB_E,
                List.of("entity/live", "entity/draft", "entity/arch", "entity/nope"));
        assertThat(exists).containsEntry("entity/live", true)
                .containsEntry("entity/draft", true)
                .containsEntry("entity/arch", false)
                .containsEntry("entity/nope", false);

        assertThat(repo.listAllSlugs(KB_E))
                .containsExactlyInAnyOrder("entity/live", "entity/draft");
        assertThat(repo.existsSlugs(KB_E, List.of())).isEmpty();
    }

    /** 规范化标题匹配：去空白 + 小写后相等才命中，且排除归档 */
    @Test
    void findPagesByNormalizedTitlesMatchesWhitespaceFoldedTitles() {
        WikiPage a = makeWikiPage(KB_N, "entity/a", "entity", "published");
        a.setTitle("RAG  Pipeline");
        repo.create(a);
        WikiPage archived = makeWikiPage(KB_N, "entity/b", "entity", "archived");
        archived.setTitle("RAG Pipeline");
        repo.create(archived);
        repo.create(makeWikiPage(KB_N, "concept/c", "concept", "published"));

        assertThat(repo.findPagesByNormalizedTitles(KB_N, "entity", List.of("ragpipeline")))
                .extracting("slug").containsExactly("entity/a");
        assertThat(repo.findPagesByNormalizedTitle(KB_N, "entity", "ragpipeline")).hasSize(1);
        assertThat(repo.findPagesByNormalizedTitles(KB_N, "entity", List.of("", "  "))).isEmpty();
    }

    // ──────────────────────────── 版本语义 ────────────────────────────

    /** UpdateMeta / UpdateAutoLinkedContent 不递增 version */
    @Test
    void bookkeepingWritesDoNotBumpVersion() {
        WikiPage page = makeWikiPage(KB_V, "concept/v", "concept", "published");
        repo.create(page);
        assertThat(page.getVersion()).isEqualTo(1);

        page.setInLinks(List.of("index"));
        page.setOutLinks(List.of("concept/o"));
        page.setAliases(List.of("别名"));
        repo.updateMeta(page);
        WikiPage afterMeta = repo.getBySlug(KB_V, "concept/v");
        assertThat(afterMeta.getVersion()).isEqualTo(1);
        assertThat(afterMeta.getInLinks()).containsExactly("index");
        assertThat(afterMeta.getAliases()).containsExactly("别名");

        afterMeta.setContent("decorated [[concept/o]]");
        afterMeta.setOutLinks(List.of("concept/o"));
        repo.updateAutoLinkedContent(afterMeta);
        WikiPage afterAuto = repo.getBySlug(KB_V, "concept/v");
        assertThat(afterAuto.getVersion()).isEqualTo(1);
        assertThat(afterAuto.getContent()).isEqualTo("decorated [[concept/o]]");

        // 而 Update 递增版本
        afterAuto.setContent("real edit");
        repo.update(afterAuto);
        assertThat(afterAuto.getVersion()).isEqualTo(2);
        assertThat(repo.getBySlug(KB_V, "concept/v").getVersion()).isEqualTo(2);
    }

    /** Update 走显式列映射，因此"清空字段"也能落库（零值不会被跳过） */
    @Test
    void updatePersistsClearedFields() {
        WikiPage page = makeWikiPage(KB_CLR, "concept/c", "concept", "published");
        repo.create(page);

        WikiPage loaded = repo.getBySlug(KB_CLR, "concept/c");
        loaded.setSummary("");
        loaded.setAliases(List.of());
        repo.update(loaded);

        WikiPage after = repo.getBySlug(KB_CLR, "concept/c");
        assertThat(after.getSummary()).isEmpty();
        assertThat(after.getAliases()).isEmpty();
        assertThat(after.getVersion()).isEqualTo(2);
    }

    /** 软删除后，每条读路径都看不到该行 */
    @Test
    void softDeleteHidesPageFromEveryReadPath() {
        repo.create(makeWikiPage(KB_D, "entity/gone", "entity", "published"));
        repo.delete(KB_D, "entity/gone");

        assertThatThrownBy(() -> repo.getBySlug(KB_D, "entity/gone"))
                .isInstanceOf(WikiPageNotFoundException.class);
        assertThat(repo.listAll(KB_D)).isEmpty();
        assertThat(repo.countByType(KB_D)).isEmpty();
        assertThat(repo.listPagesCursor(KB_D, null, 10).pages()).isEmpty();
        assertThatThrownBy(() -> repo.delete(KB_D, "entity/gone"))
                .isInstanceOf(WikiPageNotFoundException.class);
    }

    /** Search：命中位置分档（title > slug > summary > content），limit 默认 10 / 上限 50 */
    @Test
    void searchRanksByHitLocation() {
        WikiPage titleHit = makeWikiPage(KB_S, "entity/x1", "entity", "published");
        titleHit.setTitle("RAG");
        repo.create(titleHit);

        WikiPage contentHit = makeWikiPage(KB_S, "entity/x2", "entity", "published");
        contentHit.setTitle("Other");
        contentHit.setContent("mentions RAG in body");
        repo.create(contentHit);

        WikiPage archived = makeWikiPage(KB_S, "entity/x3", "entity", "archived");
        archived.setTitle("RAG");
        repo.create(archived);

        List<WikiPage> hits = repo.search(KB_S, "RAG", 10);
        assertThat(hits).extracting(WikiPage::getSlug).containsExactly("entity/x1", "entity/x2");
        assertThat(repo.search(KB_S, "RAG", 0)).hasSize(2);
    }

    /** 页面问题：创建 / 按 slug+status 过滤 / 改状态 */
    @Test
    void pageIssuesCrud() {
        WikiPageIssue issue = new WikiPageIssue();
        issue.setId(IdWorker.getId());
        issue.setTenantId(TENANT);
        issue.setKnowledgeBaseId(KB_I);
        issue.setSlug("entity/a");
        issue.setIssueType("broken_link");
        issue.setDescription("死链");
        issue.setSuspectedKnowledgeIds(List.of(Long.toString(SUM_DOC_ONE)));
        issue.setStatus("pending");
        issue.setReportedBy("agent");
        repo.createIssue(issue);

        WikiPageIssue done = new WikiPageIssue();
        done.setId(IdWorker.getId());
        done.setTenantId(TENANT);
        done.setKnowledgeBaseId(KB_I);
        done.setSlug("entity/b");
        done.setIssueType("stale");
        done.setDescription("过期");
        done.setStatus("resolved");
        done.setReportedBy("user");
        repo.createIssue(done);

        assertThat(repo.listIssues(KB_I, "", "")).hasSize(2);
        assertThat(repo.listIssues(KB_I, "entity/a", "")).hasSize(1);
        assertThat(repo.listIssues(KB_I, "", "resolved")).hasSize(1);
        assertThat(repo.listIssues(KB_I, "", "resolved").get(0).getSuspectedKnowledgeIds()).isEmpty();

        repo.updateIssueStatus(issue.getId(), "resolved");
        assertThat(repo.listIssues(KB_I, "entity/a", "").get(0).getStatus()).isEqualTo("resolved");
    }

    /** 浅拷贝：构造独立的值副本（模拟一份陈旧读） */
    private static WikiPage copyOf(WikiPage src) {
        WikiPage p = new WikiPage();
        p.setId(src.getId());
        p.setTenantId(src.getTenantId());
        p.setKnowledgeBaseId(src.getKnowledgeBaseId());
        p.setSlug(src.getSlug());
        p.setTitle(src.getTitle());
        p.setPageType(src.getPageType());
        p.setStatus(src.getStatus());
        p.setContent(src.getContent());
        p.setSummary(src.getSummary());
        p.setAliases(src.getAliases());
        p.setParentSlug(src.getParentSlug());
        p.setFolderId(src.getFolderId());
        p.setCategoryPath(src.getCategoryPath());
        p.setWikiPath(src.getWikiPath());
        p.setDepth(src.getDepth());
        p.setSortOrder(src.getSortOrder());
        p.setSourceRefs(src.getSourceRefs());
        p.setChunkRefs(src.getChunkRefs());
        p.setInLinks(src.getInLinks());
        p.setOutLinks(src.getOutLinks());
        p.setPageMetadata(src.getPageMetadata());
        p.setVersion(src.getVersion());
        p.setLastEditSource(src.getLastEditSource());
        p.setLastEditorId(src.getLastEditorId());
        p.setCreatedAt(src.getCreatedAt());
        p.setUpdatedAt(src.getUpdatedAt());
        return p;
    }
}
