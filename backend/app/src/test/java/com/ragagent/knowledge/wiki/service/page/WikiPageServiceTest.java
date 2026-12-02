package com.ragagent.knowledge.wiki.service.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.TestSchema;
import com.ragagent.knowledge.api.wiki.WikiException;
import com.ragagent.knowledge.wiki.WikiConstants;
import com.ragagent.knowledge.wiki.api.WikiIndex;
import com.ragagent.knowledge.wiki.api.WikiIndexEntry;
import com.ragagent.knowledge.wiki.domain.WikiPage;
import com.ragagent.knowledge.wiki.domain.WikiPageIssue;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolder;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderConflictException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNode;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotEmptyException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotFoundException;
import com.ragagent.knowledge.wiki.domain.page.WikiPageListRequest;
import com.ragagent.knowledge.wiki.domain.page.WikiPageLite;
import com.ragagent.knowledge.wiki.domain.page.WikiStats;
import com.ragagent.knowledge.wiki.repository.WikiFolderRepository;
import com.ragagent.knowledge.wiki.repository.WikiPageRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wiki 页面服务的测试。
 *
 * <p>覆盖：纯函数（parseOutLinks / normalizeSlug / stripWikiInlineChunkCitations /
 * normalizeWikiHierarchy / normalizeWikiIndexEntryHierarchy / containsString /
 * removeString）+ 需要真库的用例（PruneEmptyFolderChains / UpdatePage 的别名持久化 /
 * RepairContentLinks / FindPagesByNormalizedTitle / MovePage）。</p>
 *
 * <p>用共享的 H2 内存库 + {@link TestSchema}（DDL 统一收敛在 TestSchema，禁止在测试类里私建表）。</p>
 *
 * <p>图谱部分单独在 {@link WikiGraphCalculatorTest} 里逐分支覆盖。</p>
 */
@SpringBootTest
class WikiPageServiceTest {

    private static final long KB_PRUNE = 9101L;
    private static final long KB_ALIAS = 9102L;
    private static final long KB_REPAIR = 9103L;
    private static final long KB_REPAIR_SELF = 9104L;
    private static final long KB_TITLE = 9105L;
    private static final long KB_MOVE = 9106L;
    private static final long KB_FOLDER = 9107L;
    private static final long KB_INDEX = 9108L;
    private static final long KB_INDEX_VIEW = 9109L;
    private static final long KB_INDEX_TYPES = 9110L;
    private static final long KB_INDEX_BAD = 9111L;
    private static final long KB_LINKS = 9112L;
    private static final long KB_AUTO = 9113L;
    private static final long KB_REBUILD = 9114L;
    private static final long KB_STATS = 9115L;
    private static final long KB_PASS = 9116L;
    private static final long KB_ISSUE = 9117L;
    private static final long UNKNOWN_KB = 999001L;
    private static final long UNKNOWN_FOLDER = 999002L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private WikiPageRepository repo;

    @Autowired
    private WikiFolderRepository folderRepo;
    @Autowired
    private WikiPageService svc;

    @BeforeEach
    void setUp() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    // ──────────────────────────── parseOutLinks ────────────────────────────

    /**
     * parseOutLinks 的表用例。
     *
     * <p>{@code parseOutLinks} 不用实例状态，故为 static。分隔符用 {@code ;}
     * 是因为正文里含 {@code [[a|b]]} 的竖线。</p>
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = ';', value = {
            "single link                 ; See [[entity/acme-corp]] for details.                        ; entity/acme-corp",
            "pipe syntax                 ; See [[entity/acme-corp|Acme Corp]] for details.              ; entity/acme-corp",
            "mixed pipe and bare         ; See [[entity/acme-corp|Acme Corp]] and [[concept/rag]] here. ; entity/acme-corp,concept/rag",
            "link with spaces normalized ; See [[Entity/Acme Corp]] for details.                        ; entity/acme-corp",
    })
    void parseOutLinksTable(String name, String content, String want) {
        assertThat(WikiPageLinkService.parseOutLinks(content.trim()))
                .isEqualTo(List.of(want.split(",", -1)));
    }

    @Test
    void parseOutLinksMultiple() {
        assertThat(WikiPageLinkService.parseOutLinks(
                "See [[entity/acme-corp]] and [[concept/rag]] for details."))
                .containsExactly("entity/acme-corp", "concept/rag");
    }

    @Test
    void parseOutLinksDeduplicates() {
        assertThat(WikiPageLinkService.parseOutLinks(
                "See [[entity/acme-corp]] and also [[entity/acme-corp]] again."))
                .containsExactly("entity/acme-corp");
    }

    @Test
    void parseOutLinksNoLinks() {
        assertThat(WikiPageLinkService.parseOutLinks("Just plain text without any links."))
                .isEmpty();
    }

    @Test
    void parseOutLinksEmptyContent() {
        assertThat(WikiPageLinkService.parseOutLinks("")).isEmpty();
    }

    /** 嵌套方括号不是链接：{@code [not [a] link]} 不含 {@code [[} */
    @Test
    void parseOutLinksNestedBracketsIgnored() {
        assertThat(WikiPageLinkService.parseOutLinks("Not a link: [not [a] link]")).isEmpty();
    }

    // ──────────────────────────── normalizeSlug ────────────────────────────

    /** slug 归一化：小写、空白转连字符 */
    @ParameterizedTest
    @CsvSource({
            "Entity/Acme Corp,entity/acme-corp",
            "UPPER-CASE,upper-case",
            "already-ok,already-ok",
    })
    void normalizeSlug(String input, String want) {
        assertThat(WikiPageLinkService.normalizeSlug(input)).isEqualTo(want);
    }

    @Test
    void normalizeSlugTrims() {
        assertThat(WikiPageLinkService.normalizeSlug("  hello  ")).isEqualTo("hello");
    }

    @Test
    void normalizeSlugEmpty() {
        assertThat(WikiPageLinkService.normalizeSlug("")).isEmpty();
    }

    /** 取 slug 的命名空间前缀（首个 / 之前） */
    @Test
    void slugNamespace() {
        assertThat(WikiPageLinkService.slugNamespace("summary/abc")).isEqualTo("summary");
        assertThat(WikiPageLinkService.slugNamespace("noslash")).isEmpty();
        assertThat(WikiPageLinkService.slugNamespace("a/b/c")).isEqualTo("a");
    }

    // ──────────────────── stripWikiInlineChunkCitations ────────────────────

    /** 剥离内联 chunk 引用 */
    @Test
    void stripWikiInlineChunkCitations() {
        String input = "[**橡皮障夹**](#)**钳**\n\n夹钳是用于夹持橡皮障夹的专用器械[c003]。"
                + "手柄便于操作 [c003]。多个来源[c003, c1000]。";
        String want = "[**橡皮障夹**](#)**钳**\n\n夹钳是用于夹持橡皮障夹的专用器械。"
                + "手柄便于操作。多个来源。";
        assertThat(WikiPageLinkService.stripWikiInlineChunkCitations(input)).isEqualTo(want);
    }

    /** 普通 markdown 与页面链接不被误伤 */
    @Test
    void stripWikiInlineChunkCitationsPreservesOrdinaryMarkdown() {
        String input = "保留 [citation]、[C003]、[c12] 和 [[concept/c003|页面链接]]。";
        assertThat(WikiPageLinkService.stripWikiInlineChunkCitations(input)).isEqualTo(input);
    }

    // ──────────────────────── normalizeWikiHierarchy ────────────────────────

    /** 层级清洗：丢掉模型分类噪声 */
    @Test
    void normalizeWikiHierarchyCleansModelCategoryNoise() {
        WikiPage page = new WikiPage();
        page.setSlug("concept/ai-knowledge");
        page.setTitle("AI时代的知识困境");
        page.setPageType(WikiConstants.PAGE_TYPE_CONCEPT);
        page.setCategoryPath(new ArrayList<>(
                List.of("概念/爱护花草", " 实体/标牌 ", "摘要", "生态/平台", "多余层级")));

        DefaultWikiPageService.normalizeWikiHierarchy(page);

        assertThat(page.getCategoryPath()).containsExactly("爱护花草", "标牌", "生态");
        assertThat(page.getDepth()).isEqualTo(3);
        assertThat(page.getWikiPath()).isEqualTo("concept/爱护花草/标牌/生态/AI时代的知识困境");
    }

    /** 文件夹支撑的路径保持原样 */
    @Test
    void normalizeWikiHierarchyKeepsFolderBackedPathVerbatim() {
        WikiPage page = new WikiPage();
        page.setSlug("concept/plan");
        page.setTitle("将计就计");
        page.setPageType(WikiConstants.PAGE_TYPE_CONCEPT);
        page.setFolderId(8001L);
        page.setCategoryPath(new ArrayList<>(List.of("概念", " 概念 ", "Concepts", "")));

        DefaultWikiPageService.normalizeWikiHierarchy(page);

        assertThat(page.getCategoryPath()).containsExactly("概念", "概念", "Concepts");
        assertThat(page.getDepth()).isEqualTo(3);
        assertThat(page.getWikiPath()).isEqualTo("concept/概念/概念/Concepts/将计就计");
    }

    /** 索引条目的层级清洗 */
    @Test
    void normalizeWikiIndexEntryHierarchyCleansModelCategoryNoise() {
        WikiIndexEntry entry = new WikiIndexEntry();
        entry.setSlug("entity/sign");
        entry.setTitle("爱护花草标牌");
        entry.setCategoryPath(new ArrayList<>(List.of("实体/标牌", "概念", "生态/行为倡导")));

        DefaultWikiPageService.normalizeWikiIndexEntryHierarchy(entry, WikiConstants.PAGE_TYPE_ENTITY);

        assertThat(entry.getCategoryPath()).containsExactly("标牌", "生态", "行为倡导");
        assertThat(entry.getWikiPath()).isEqualTo("entity/标牌/生态/行为倡导/爱护花草标牌");
    }

    // ──────────────────────── containsString / removeString ────────────────────────

    /** 包含判定（null 安全） */
    @Test
    void containsString() {
        List<String> slice = List.of("a", "b", "c");
        assertThat(DefaultWikiPageService.containsString(slice, "b")).isTrue();
        assertThat(DefaultWikiPageService.containsString(slice, "d")).isFalse();
        assertThat(DefaultWikiPageService.containsString(null, "a")).isFalse();
    }

    /** 移除<b>所有</b>匹配项 */
    @Test
    void removeString() {
        List<String> slice = List.of("a", "b", "c", "b");
        assertThat(WikiPageLinkService.removeString(slice, "b")).containsExactly("a", "c");
        assertThat(WikiPageLinkService.removeString(slice, "z")).hasSize(4);
    }

    // ──────────────────────── PruneEmptyFolderChains ────────────────────────

    /**
     * <p>只删候选链上确实空掉的祖先：有别的占用子节点的祖先保留，
     * 受影响链之外的空文件夹也保留。</p>
     */
    @Test
    void pruneEmptyFolderChainsDeletesOnlyEmptyCandidateAncestors() {
        OffsetDateTime now = OffsetDateTime.now();
        createFolder(KB_PRUNE, 8001L, WikiConstants.FOLDER_ROOT_ID, "Topic", "Topic", 1, now);
        createFolder(KB_PRUNE, 8002L, 8001L, "Empty", "Topic/Empty", 2, now);
        createFolder(KB_PRUNE, 8003L, 8001L, "Occupied", "Topic/Occupied", 2, now);
        createFolder(KB_PRUNE, 8004L, WikiConstants.FOLDER_ROOT_ID, "Empty chain",
                "Empty chain", 1, now);
        createFolder(KB_PRUNE, 8005L, 8004L, "Leaf", "Empty chain/Leaf", 2, now);
        createFolder(KB_PRUNE, 8006L, WikiConstants.FOLDER_ROOT_ID, "Keep me", "Keep me", 1, now);

        repo.create(page(KB_PRUNE, "entity/occupied", "Occupied",
                WikiConstants.PAGE_TYPE_ENTITY, WikiConstants.STATUS_PUBLISHED,
                8003L, now));

        List<String> deleted = svc.pruneEmptyFolderChains(KB_PRUNE,
                List.of("8002", "8005"));
        assertThat(deleted).containsExactlyInAnyOrder("8002", "8005", "8004");

        assertThat(folderRepo.getFolderById(KB_PRUNE, 8001L))
                .as("ancestor with another occupied child must remain").isNotNull();
        assertThat(folderRepo.getFolderById(KB_PRUNE, 8003L)).isNotNull();
        assertThat(folderRepo.getFolderById(KB_PRUNE, 8006L))
                .as("empty folders outside the affected chains must remain").isNotNull();
    }

    /** 空入参 → 返回 null */
    @Test
    void pruneEmptyFolderChainsEmptyInput() {
        assertThat(svc.pruneEmptyFolderChains(KB_PRUNE, List.of())).isNull();
        assertThat(svc.pruneEmptyFolderChains(KB_PRUNE, null)).isNull();
    }

    // ──────────────────── UpdatePage 的别名持久化 ────────────────────

    /** 别名的持久化与清空 */
    @Test
    void updateWikiPagePersistsAndClearsAliases() {
        WikiPage page = svc.createPage(newPage(KB_ALIAS, "concept/alias", "Alias",
                WikiConstants.PAGE_TYPE_CONCEPT, "summary", "content", List.of("old")));

        page.setAliases(new ArrayList<>(List.of("new", "alternate")));
        WikiPage updated = svc.updatePage(page);
        assertThat(updated.getAliases()).containsExactly("new", "alternate");
        assertThat(updated.getVersion()).isEqualTo(2);

        updated.setAliases(new ArrayList<>());
        WikiPage cleared = svc.updatePage(updated);
        assertThat(cleared.getAliases()).isEmpty();
        assertThat(cleared.getVersion()).isEqualTo(3);

        WikiPage stored = svc.getPageBySlug(KB_ALIAS, "concept/alias");
        assertThat(stored.getAliases()).isEmpty();
    }

    // ──────────────────────────── RepairContentLinks ────────────────────────────

    /** 内容链接修复（3 个子用例合一，避免重复建库） */
    @Test
    void repairContentLinks() {
        OffsetDateTime now = OffsetDateTime.now();

        // 真摘要页（干净的 UUID slug）+ 一个干扰摘要 + 一个实体
        String realSummary = "summary/07a20bb1-a662-47cf-9929-06fb5d5b5b5e";
        seedPage(KB_REPAIR, realSummary, "Weknora 试错记录.md - Summary",
                WikiConstants.PAGE_TYPE_SUMMARY, now);
        seedPage(KB_REPAIR, "summary/fcadcaab-e094-4037-b71c-9edfdcdba058", "Another Doc - Summary",
                WikiConstants.PAGE_TYPE_SUMMARY, now);
        seedPage(KB_REPAIR, "entity/mongodb", "MongoDB", WikiConstants.PAGE_TYPE_ENTITY, now);

        // 子用例 1：被弄花的 UUID 摘要链接经 bigram 修复
        // 最后一组里多插了一个十六进制位——精确查找会 404
        String mangled = "See [[summary/07a20bb1-a662-47cf-9929-06fb14d5b14b14e"
                + "|Weknora 试错记录.md - Summary]] for context.";
        WikiPageService.RepairResult r1 = svc.repairContentLinks(KB_REPAIR, "synthesis/notes", mangled);
        assertThat(r1.changed()).as("expected the mangled summary link to be rewritten").isTrue();
        assertThat(r1.content()).contains("[[" + realSummary + "|Weknora 试错记录.md - Summary]]");
        assertThat(r1.content()).doesNotContain("06fb14d5b14b14e");

        // 子用例 2：活跃链接原样不动
        String fine = "Fine: [[entity/mongodb]] and [[" + realSummary + "]].";
        WikiPageService.RepairResult r2 = svc.repairContentLinks(KB_REPAIR, "synthesis/notes", fine);
        assertThat(r2.changed()).isFalse();
        assertThat(r2.content()).isEqualTo(fine);

        // 子用例 3：解析不了的死链原样保留，绝不剥离
        String pending = "Pending: [[entity/some-brand-new-topic|New Topic]].";
        WikiPageService.RepairResult r3 = svc.repairContentLinks(KB_REPAIR, "synthesis/notes", pending);
        assertThat(r3.changed()).isFalse();
        assertThat(r3.content())
                .as("unresolvable links must be preserved verbatim, not stripped")
                .isEqualTo(pending);
    }

    /** 空正文 / 无出链时是 no-op */
    @Test
    void repairContentLinksShortCircuits() {
        assertThat(svc.repairContentLinks(KB_REPAIR, "x", "   ").changed()).isFalse();
        assertThat(svc.repairContentLinks(KB_REPAIR, "x", "no links here").changed()).isFalse();
    }

    /** 指向自身的链接不被重写 */
    @Test
    void repairContentLinksSkipsSelfSlug() {
        OffsetDateTime now = OffsetDateTime.now();
        seedPage(KB_REPAIR_SELF, "synthesis/notes", "Notes", WikiConstants.PAGE_TYPE_SYNTHESIS, now);
        String content = "Self: [[synthesis/notes]].";
        WikiPageService.RepairResult r = svc.repairContentLinks(KB_REPAIR_SELF, "synthesis/notes", content);
        assertThat(r.changed()).isFalse();
        assertThat(r.content()).isEqualTo(content);
    }

    // ──────────────────── FindPagesByNormalizedTitle ────────────────────

    /** 归一化标题匹配容忍空白差异 */
    @Test
    void findPagesByNormalizedTitleMatchesWhitespace() {
        OffsetDateTime now = OffsetDateTime.now();
        repo.create(page(KB_TITLE, "entity/confucius", "孔 子",
                WikiConstants.PAGE_TYPE_ENTITY, WikiConstants.STATUS_PUBLISHED, null, now));
        repo.create(page(KB_TITLE, "concept/yuyan", "《寓言》",
                WikiConstants.PAGE_TYPE_CONCEPT, WikiConstants.STATUS_PUBLISHED, null, now));

        List<WikiPageLite> pages =
                svc.findPagesByNormalizedTitle(KB_TITLE, WikiConstants.PAGE_TYPE_ENTITY, "孔子");
        assertThat(pages).hasSize(1);
        assertThat(pages.get(0).getSlug()).isEqualTo("entity/confucius");

        assertThat(svc.findPagesByNormalizedTitle(KB_TITLE, WikiConstants.PAGE_TYPE_CONCEPT, "寓言"))
                .as("punctuation-significant titles must stay distinct")
                .isEmpty();

        repo.create(page(KB_TITLE, "entity/mencius", "孟子",
                WikiConstants.PAGE_TYPE_ENTITY, WikiConstants.STATUS_PUBLISHED, null, now));
        List<WikiPageLite> batched = svc.findPagesByNormalizedTitles(
                KB_TITLE, WikiConstants.PAGE_TYPE_ENTITY, List.of("孔子", "孟子", "孔子"));
        assertThat(batched).hasSize(2);
        assertThat(batched.stream().map(WikiPageLite::getSlug).toList())
                .containsExactlyInAnyOrder("entity/confucius", "entity/mencius");
    }

    // ──────────────────── MovePage + ListPages ────────────────────

    /**
     * 移动到「概念」这种类型标签同名文件夹后，层级必须保留，且经 ListPages
     * 读回时也不能被清洗掉（目录树正是靠这些字段定位页面）。
     */
    @Test
    void movePageIntoTypeLabelNamedFolderKeepsHierarchy() {
        OffsetDateTime now = OffsetDateTime.now();

        WikiFolder folder = svc.createFolder(KB_MOVE, 1L, WikiConstants.FOLDER_ROOT_ID, "概念");
        repo.create(page(KB_MOVE, "concept/plan", "将计就计",
                WikiConstants.PAGE_TYPE_CONCEPT, WikiConstants.STATUS_PUBLISHED, null, now));

        WikiPage moved = svc.movePage(KB_MOVE, "concept/plan", folder.getId());
        assertThat(moved.getFolderId()).isEqualTo(folder.getId());

        WikiPage stored = repo.getBySlug(KB_MOVE, "concept/plan");
        assertThat(stored.getFolderId()).isEqualTo(folder.getId());
        assertThat(stored.getCategoryPath()).containsExactly("概念");
        assertThat(stored.getDepth()).isEqualTo(1);
        assertThat(stored.getWikiPath()).isEqualTo("concept/概念/将计就计");

        WikiPageListRequest req = new WikiPageListRequest();
        req.setKnowledgeBaseId(KB_MOVE);
        req.setFolderId(folder.getId());
        List<WikiPage> listed = svc.listPages(req).getPages();
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).getCategoryPath()).containsExactly("概念");
        assertThat(listed.get(0).getDepth()).isEqualTo(1);
        assertThat(listed.get(0).getWikiPath()).isEqualTo("concept/概念/将计就计");
    }

    // ──────────────────── 文件夹树补充用例 ────────────────────

    /** CreateFolder：同级重名 → {@code WikiFolderConflictException} */
    @Test
    void createFolderRejectsDuplicateSiblingName() {
        svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "AI");
        assertThatThrownBy(() -> svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "AI"))
                .isInstanceOf(WikiFolderConflictException.class);
    }

    /** CreateFolder：未知父节点 → not found */
    @Test
    void createFolderRejectsUnknownParent() {
        assertThatThrownBy(() -> svc.createFolder(KB_FOLDER, 1L, UNKNOWN_FOLDER, "AI"))
                .isInstanceOf(WikiFolderNotFoundException.class);
    }

    /** CreateFolder：空名 / 含分隔符 → {@code WikiException} */
    @Test
    void createFolderValidatesName() {
        assertThatThrownBy(() -> svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "  "))
                .isInstanceOf(WikiException.class)
                .hasMessage("folder name is required");
        assertThatThrownBy(() -> svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "a/b"))
                .isInstanceOf(WikiException.class)
                .hasMessageContaining("must not contain a path separator");
    }

    /** DeleteFolder：非空 → {@code WikiFolderNotEmptyException} */
    @Test
    void deleteFolderRejectsNonEmpty() {
        WikiFolder parent = svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "Parent");
        svc.createFolder(KB_FOLDER, 1L, parent.getId(), "Child");
        assertThatThrownBy(() -> svc.deleteFolder(KB_FOLDER, parent.getId()))
                .isInstanceOf(WikiFolderNotEmptyException.class);

        // 先删子再删父才成功
        WikiFolder child = folderRepo.getChildFolderByName(KB_FOLDER, parent.getId(), "Child");
        svc.deleteFolder(KB_FOLDER, child.getId());
        svc.deleteFolder(KB_FOLDER, parent.getId());
        assertThatThrownBy(() -> folderRepo.getFolderById(KB_FOLDER, parent.getId()))
                .isInstanceOf(WikiFolderNotFoundException.class);
    }

    /** RenameOrMoveFolder：移进自己的后代 → 拒绝（防成环） */
    @Test
    void renameOrMoveFolderRejectsCycle() {
        WikiFolder parent = svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "Parent");
        WikiFolder child = svc.createFolder(KB_FOLDER, 1L, parent.getId(), "Child");
        assertThatThrownBy(() -> svc.renameOrMoveFolder(KB_FOLDER, parent.getId(), "",
                child.getId(), true))
                .isInstanceOf(WikiException.class)
                .hasMessage("cannot move a folder into its own descendant");
    }

    /** RenameOrMoveFolder：改名重算整棵子树的 path/depth 与页面的缓存路径 */
    @Test
    void renameFolderRecomputesSubtreeAndPages() {
        OffsetDateTime now = OffsetDateTime.now();
        WikiFolder parent = svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "Old");
        WikiFolder child = svc.createFolder(KB_FOLDER, 1L, parent.getId(), "Leaf");
        repo.create(page(KB_FOLDER, "entity/p1", "P1", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_PUBLISHED, null, now));
        svc.movePage(KB_FOLDER, "entity/p1", child.getId());
        assertThat(repo.getBySlug(KB_FOLDER, "entity/p1").getCategoryPath())
                .containsExactly("Old", "Leaf");

        svc.renameOrMoveFolder(KB_FOLDER, parent.getId(), "New", null, false);

        assertThat(folderRepo.getFolderById(KB_FOLDER, parent.getId()).getPath()).isEqualTo("New");
        assertThat(folderRepo.getFolderById(KB_FOLDER, parent.getId()).getDepth()).isEqualTo(1);
        assertThat(folderRepo.getFolderById(KB_FOLDER, child.getId()).getPath()).isEqualTo("New/Leaf");
        assertThat(folderRepo.getFolderById(KB_FOLDER, child.getId()).getDepth()).isEqualTo(2);
        WikiPage p1 = repo.getBySlug(KB_FOLDER, "entity/p1");
        assertThat(p1.getCategoryPath()).containsExactly("New", "Leaf");
        assertThat(p1.getWikiPath()).isEqualTo("entity/New/Leaf/P1");
    }

    /** RenameOrMoveFolder：无变化时是 no-op（原样返回同一行） */
    @Test
    void renameOrMoveFolderNoop() {
        // 直接落库一个稳定的数值 id；服务创建会分配雪花 id，无法在断言里复用固定值
        createFolder(KB_FOLDER, 42L, WikiConstants.FOLDER_ROOT_ID, "Same", "Same", 1,
                OffsetDateTime.now());
        WikiFolder again = svc.renameOrMoveFolder(KB_FOLDER, 42L, "", null, false);
        assertThat(again.getId()).isEqualTo(42L);
        assertThat(again.getPath()).isEqualTo("Same");
    }

    /** FindOrCreateFolderPath：逐层建出缺失的中间文件夹，返回叶子 id 与清洗后的路径 */
    @Test
    void findOrCreateFolderPathCreatesMissingIntermediate() {
        WikiPageService.FindOrCreateResult r =
                svc.findOrCreateFolderPath(KB_FOLDER, 1L, List.of("AI", "RAG"));
        assertThat(r.path()).containsExactly("AI", "RAG");
        assertThat(r.folderId()).isNotEmpty();
        assertThat(folderRepo.getFolderById(KB_FOLDER, Long.parseLong(r.folderId())).getPath())
                .isEqualTo("AI/RAG");

        // 二次调用必须复用，不重复创建
        assertThat(svc.findOrCreateFolderPath(KB_FOLDER, 1L, List.of("AI", "RAG")).folderId())
                .isEqualTo(r.folderId());
    }

    /** FindOrCreateFolderPath：空路径解析到根（"0"），路径为 null */
    @Test
    void findOrCreateFolderPathEmptyIsRoot() {
        WikiPageService.FindOrCreateResult r = svc.findOrCreateFolderPath(KB_FOLDER, 1L, List.of());
        assertThat(r.folderId()).isEqualTo("0");
        assertThat(r.path()).isNull();
    }

    /** applyFolderToPage：引用未知文件夹 → 硬错误（绝不静默放错位置） */
    @Test
    void movePageToUnknownFolderFails() {
        OffsetDateTime now = OffsetDateTime.now();
        repo.create(page(KB_FOLDER, "entity/p1", "P1", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_PUBLISHED, null, now));
        assertThatThrownBy(() -> svc.movePage(KB_FOLDER, "entity/p1", UNKNOWN_FOLDER))
                .isInstanceOf(WikiException.class)
                .hasMessageContaining("wiki page references unknown folder");
    }

    // ──────────────────── ListChildFolders 递归计数 ────────────────────

    /**
     * PageCount 是递归的：父文件夹反映其下所有内容；空文件夹只在请求多个类型
     * （合并视图）时列出。
     */
    @Test
    void listChildFoldersCountsRecursively() {
        OffsetDateTime now = OffsetDateTime.now();
        WikiFolder parent = svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "Topic");
        WikiFolder leaf = svc.createFolder(KB_FOLDER, 1L, parent.getId(), "Leaf");
        svc.createFolder(KB_FOLDER, 1L, WikiConstants.FOLDER_ROOT_ID, "Empty");

        repo.create(page(KB_FOLDER, "entity/x", "X", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_PUBLISHED, leaf.getId(), now));

        List<WikiFolderNode> nodes =
                svc.listChildFolders(KB_FOLDER, WikiConstants.FOLDER_ROOT_ID,
                        List.of(WikiConstants.PAGE_TYPE_ENTITY));
        // 单类型视图：空容器不列出
        assertThat(nodes).extracting(WikiFolderNode::getFolder)
                .extracting(WikiFolder::getName).containsExactly("Topic");
        assertThat(nodes.get(0).getPageCount()).as("页数含整棵子树").isEqualTo(1);
        assertThat(nodes.get(0).isHasChildren()).isTrue();

        // 合并视图（多个类型）：完全空的容器也列出
        List<WikiFolderNode> merged = svc.listChildFolders(KB_FOLDER, WikiConstants.FOLDER_ROOT_ID,
                List.of(WikiConstants.PAGE_TYPE_ENTITY, WikiConstants.PAGE_TYPE_CONCEPT));
        assertThat(merged).extracting(WikiFolderNode::getFolder)
                .extracting(WikiFolder::getName).containsExactlyInAnyOrder("Topic", "Empty");
    }

    // ──────────────────── GetIndex / GetIndexView ────────────────────

    /** GetIndex：不存在时建默认索引页（租户 id 取自 KB 行） */
    @Test
    void getIndexCreatesDefaultPage() {
        insertKb(KB_INDEX, 1L, true);
        WikiPage index = svc.getIndex(KB_INDEX);
        assertThat(index.getSlug()).isEqualTo("index");
        assertThat(index.getPageType()).isEqualTo(WikiConstants.PAGE_TYPE_INDEX);
        assertThat(index.getStatus()).isEqualTo(WikiConstants.STATUS_PUBLISHED);
        assertThat(index.getVersion()).isEqualTo(1);
        assertThat(index.getTenantId()).isEqualTo(1L);
        assertThat(index.getContent()).isEqualTo(DefaultWikiPageService.DEFAULT_INDEX_CONTENT);
        // 再取一次返回同一行，不再新建
        assertThat(svc.getIndex(KB_INDEX).getId()).isEqualTo(index.getId());
    }

    /** GetIndex：KB 不存在 → 报错（{@code get knowledge base: ...}） */
    @Test
    void getIndexFailsForUnknownKb() {
        assertThatThrownBy(() -> svc.getIndex(UNKNOWN_KB))
                .isInstanceOf(WikiException.class)
                .hasMessageContaining("get knowledge base");
    }

    /** GetIndexView：每类型分组 + 游标只在还有余量时给出 */
    @Test
    void getIndexViewGroupsAndCursor() {
        insertKb(KB_INDEX_VIEW, 1L, true);
        svc.getIndex(KB_INDEX_VIEW);
        OffsetDateTime now = OffsetDateTime.now();
        for (int i = 0; i < 3; i++) {
            repo.create(page(KB_INDEX_VIEW, "entity/e" + i, "E" + i,
                    WikiConstants.PAGE_TYPE_ENTITY, WikiConstants.STATUS_PUBLISHED, null, now));
        }

        WikiIndex.Response view =
                svc.getIndexView(KB_INDEX_VIEW, List.of(WikiConstants.PAGE_TYPE_ENTITY), 2, "");
        assertThat(view.getGroups()).hasSize(1);
        WikiIndex.Group g = view.getGroups().get(0);
        assertThat(g.getType()).isEqualTo(WikiConstants.PAGE_TYPE_ENTITY);
        assertThat(g.getTotal()).isEqualTo(3);
        assertThat(g.getItems()).hasSize(2);
        // 返回了满一页且后面还有余量 → 给出 cursor
        assertThat(g.getNextCursor()).isEqualTo("2");

        WikiIndex.Group g2 = svc.getIndexView(KB_INDEX_VIEW,
                List.of(WikiConstants.PAGE_TYPE_ENTITY), 2, "2").getGroups().get(0);
        assertThat(g2.getItems()).hasSize(1);
        // 短页 → 流结束，不给 cursor
        assertThat(g2.getNextCursor()).isEmpty();
    }

    /** GetIndexView：不传 pageTypes 时默认覆盖全部内容类型 */
    @Test
    void getIndexViewDefaultsToAllContentTypes() {
        insertKb(KB_INDEX_TYPES, 1L, true);
        WikiIndex.Response view = svc.getIndexView(KB_INDEX_TYPES, List.of(), 50, "");
        assertThat(view.getGroups()).extracting(WikiIndex.Group::getType)
                .containsExactlyElementsOf(DefaultWikiPageService.WIKI_INDEX_CONTENT_PAGE_TYPES);
        // intro 回落到索引页正文（建默认页时正文非空）
        assertThat(view.getIntro()).isEqualTo(DefaultWikiPageService.DEFAULT_INDEX_CONTENT);
        assertThat(view.getVersion()).isEqualTo(1);
    }

    /** GetIndexView：非法 cursor → {@code invalid cursor} */
    @Test
    void getIndexViewRejectsBadCursor() {
        insertKb(KB_INDEX_BAD, 1L, true);
        assertThatThrownBy(() -> svc.getIndexView(KB_INDEX_BAD, List.of(), 50, "abc"))
                .isInstanceOf(WikiException.class)
                .hasMessageContaining("invalid cursor");
        assertThatThrownBy(() -> svc.getIndexView(KB_INDEX_BAD, List.of(), 50, "-1"))
                .isInstanceOf(WikiException.class)
                .hasMessageContaining("invalid cursor");
    }

    // ──────────────────── 链接双向维护 ────────────────────

    /** CreatePage/UpdatePage 维护目标页入链；DeletePage 摘掉入链 */
    @Test
    void inLinksAreMaintainedBidirectionally() {
        OffsetDateTime now = OffsetDateTime.now();
        repo.create(page(KB_LINKS, "entity/t1", "T1", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_PUBLISHED, null, now));
        repo.create(page(KB_LINKS, "entity/t2", "T2", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_PUBLISHED, null, now));

        WikiPage src = newPage(KB_LINKS, "synthesis/s", "S", WikiConstants.PAGE_TYPE_SYNTHESIS,
                "", "See [[entity/t1]] and [[entity/t2]].", List.of());
        svc.createPage(src);

        assertThat(repo.getBySlug(KB_LINKS, "entity/t1").getInLinks())
                .containsExactly("synthesis/s");
        assertThat(repo.getBySlug(KB_LINKS, "entity/t2").getInLinks())
                .containsExactly("synthesis/s");

        // 改正文去掉对 t2 的引用：t2 的入链被摘掉，t1 保持
        src.setContent("Now only [[entity/t1]].");
        svc.updatePage(src);
        assertThat(repo.getBySlug(KB_LINKS, "entity/t1").getInLinks())
                .containsExactly("synthesis/s");
        assertThat(repo.getBySlug(KB_LINKS, "entity/t2").getInLinks()).isEmpty();

        // 删除源页面：t1 的入链也摘掉
        svc.deletePage(KB_LINKS, "synthesis/s");
        assertThat(repo.getBySlug(KB_LINKS, "entity/t1").getInLinks()).isEmpty();
    }

    /** UpdateAutoLinkedContent：正文与出链更新但<b>版本号不动</b> */
    @Test
    void updateAutoLinkedContentKeepsVersion() {
        WikiPage page = svc.createPage(newPage(KB_AUTO, "concept/a", "A",
                WikiConstants.PAGE_TYPE_CONCEPT, "s", "v1 body", List.of()));
        assertThat(page.getVersion()).isEqualTo(1);

        page.setContent("v1 body with [[entity/x]] added");
        svc.updateAutoLinkedContent(page);

        WikiPage stored = repo.getBySlug(KB_AUTO, "concept/a");
        assertThat(stored.getVersion()).as("机器侧链接修饰不动版本号").isEqualTo(1);
        assertThat(stored.getContent()).contains("[[entity/x]]");
        assertThat(stored.getOutLinks()).containsExactly("entity/x");
    }

    /** RebuildLinks：全量重解析（含清掉过期的入链） */
    @Test
    void rebuildLinksRebuildsEveryInLink() {
        OffsetDateTime now = OffsetDateTime.now();
        // 故意写入一条过期的入链
        WikiPage t1 = page(KB_REBUILD, "entity/t1", "T1", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_PUBLISHED, null, now);
        t1.setInLinks(new ArrayList<>(List.of("stale/slug")));
        repo.create(t1);
        repo.create(page(KB_REBUILD, "synthesis/s1", "S1", WikiConstants.PAGE_TYPE_SYNTHESIS,
                WikiConstants.STATUS_PUBLISHED, null, now));
        WikiPage s1 = repo.getBySlug(KB_REBUILD, "synthesis/s1");
        s1.setContent("Link: [[entity/t1]]");
        repo.update(s1);

        svc.rebuildLinks(KB_REBUILD);

        assertThat(repo.getBySlug(KB_REBUILD, "entity/t1").getInLinks())
                .containsExactly("synthesis/s1");
    }

    /** GetStats：计数口径（排除归档）+ 总链接数 */
    @Test
    void getStatsAggregatesCounts() {
        OffsetDateTime now = OffsetDateTime.now();
        repo.create(page(KB_STATS, "entity/t1", "T1", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_PUBLISHED, null, now));
        repo.create(page(KB_STATS, "entity/t2", "T2", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_ARCHIVED, null, now));
        WikiPage s = page(KB_STATS, "synthesis/s1", "S1", WikiConstants.PAGE_TYPE_SYNTHESIS,
                WikiConstants.STATUS_PUBLISHED, null, now);
        s.setOutLinks(new ArrayList<>(List.of("entity/t1")));
        repo.create(s);

        WikiStats stats = svc.getStats(KB_STATS);
        assertThat(stats.getTotalPages()).as("归档页不计入").isEqualTo(2);
        assertThat(stats.getTotalLinks()).isEqualTo(1);
        assertThat(stats.getPagesByType()).containsEntry(WikiConstants.PAGE_TYPE_ENTITY, 1L);
        // ⚠️ recentUpdates 走的是 List 查询——该查询只在请求显式给了
        // status 时才过滤，GetStats 的请求不带 status，因此归档页也会出现
        assertThat(stats.getRecentUpdates()).hasSize(3);
        assertThat(stats.getPendingTasks()).isZero();
        assertThat(stats.isActive()).isFalse();
    }

    /** 直通读取方法的语义（含 cursor / slug 集合 / 归档排除） */
    @Test
    void passThroughReads() {
        OffsetDateTime now = OffsetDateTime.now();
        repo.create(page(KB_PASS, "entity/t1", "Alpha", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_PUBLISHED, null, now));
        repo.create(page(KB_PASS, "entity/t2", "Beta", WikiConstants.PAGE_TYPE_ENTITY,
                WikiConstants.STATUS_ARCHIVED, null, now));

        assertThat(svc.listAllPages(KB_PASS)).hasSize(1);
        assertThat(svc.listAllSlugs(KB_PASS)).containsExactly("entity/t1");
        assertThat(svc.countByType(KB_PASS)).containsEntry(WikiConstants.PAGE_TYPE_ENTITY, 1L);
        // ⚠️ listByType<b>不带</b> archived 过滤（只按
        // kb + page_type 过滤），所以归档页也在结果里
        assertThat(svc.listByType(KB_PASS, WikiConstants.PAGE_TYPE_ENTITY)).hasSize(2);
        assertThat(svc.listBySlugs(KB_PASS, List.of("entity/t1", "entity/t2")))
                .containsKey("entity/t1");
        assertThat(svc.existsSlugs(KB_PASS, List.of("entity/t1", "entity/t2")))
                .containsEntry("entity/t1", true)
                .containsEntry("entity/t2", false);
        assertThat(svc.listPagesCursor(KB_PASS, null, 10).pages()).hasSize(1);
        assertThat(svc.searchPages(KB_PASS, "Alpha", 10)).hasSize(1);
        assertThat(svc.listDistinctCategoryPaths(KB_PASS, 10)).isEmpty();
        assertThat(svc.findPagesByNormalizedTitle(KB_PASS, WikiConstants.PAGE_TYPE_ENTITY, "alpha"))
                .hasSize(1);
        // rebuildIndexPage 故意是 no-op
        svc.rebuildIndexPage(KB_PASS);
    }

    /** 页面问题的创建 / 列表 / 状态更新 */
    @Test
    void issuesCrud() {
        WikiPageIssue issue = new WikiPageIssue();
        issue.setTenantId(1L);
        issue.setKnowledgeBaseId(KB_ISSUE);
        issue.setSlug("entity/t1");
        issue.setIssueType("contradiction");
        issue.setDescription("d");
        issue.setStatus("pending");
        issue.setReportedBy("user-1");
        WikiPageIssue saved = svc.createIssue(issue);
        assertThat(saved.getId()).isNotNull();

        assertThat(svc.listIssues(KB_ISSUE, "", "pending")).hasSize(1);
        svc.updateIssueStatus(saved.getId(), "resolved");
        assertThat(svc.listIssues(KB_ISSUE, "", "pending")).isEmpty();
        assertThat(svc.listIssues(KB_ISSUE, "", "resolved")).hasSize(1);
    }

    // ──────────────────────────── 夹具 ────────────────────────────

    private static WikiPage newPage(long kbId, String slug, String title, String pageType,
                                    String summary, String content, List<String> aliases) {
        WikiPage p = new WikiPage();
        p.setTenantId(1L);
        p.setKnowledgeBaseId(kbId);
        p.setSlug(slug);
        p.setTitle(title);
        p.setSummary(summary);
        p.setContent(content);
        p.setPageType(pageType);
        p.setAliases(new ArrayList<>(aliases));
        return p;
    }

    private static WikiPage page(long kbId, String slug, String title,
                                 String pageType, String status, Long folderId,
                                 OffsetDateTime now) {
        WikiPage p = new WikiPage();
        p.setId(IdWorker.getId());
        p.setTenantId(1L);
        p.setKnowledgeBaseId(kbId);
        p.setSlug(slug);
        p.setTitle(title);
        p.setPageType(pageType);
        p.setStatus(status);
        if (folderId != null) {
            p.setFolderId(folderId);
        }
        p.setVersion(1);
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        return p;
    }

    private void seedPage(long kbId, String slug, String title, String pageType,
                          OffsetDateTime now) {
        repo.create(page(kbId, slug, title, pageType,
                WikiConstants.STATUS_PUBLISHED, null, now));
    }

    private void createFolder(long kbId, long id, long parentId, String name, String path,
                              int depth, OffsetDateTime now) {
        WikiFolder f = new WikiFolder();
        f.setId(id);
        f.setTenantId(1L);
        f.setKnowledgeBaseId(kbId);
        f.setParentId(parentId);
        f.setName(name);
        f.setPath(path);
        f.setDepth(depth);
        f.setCreatedAt(now);
        f.setUpdatedAt(now);
        folderRepo.createFolder(f);
    }

    /** 直接插一行 KB（默认索引页需要 KB 行提供 tenant id） */
    private void insertKb(long kbId, long tenantId, boolean wikiEnabled) {
        jdbc.update("INSERT INTO knowledge_bases (id, name, tenant_id, type, indexing_strategy) "
                        + "VALUES (?, ?, ?, 'document', ?)",
                kbId, Long.toString(kbId), tenantId,
                "{\"vectorEnabled\":false,\"keywordEnabled\":false,\"wikiEnabled\":"
                        + wikiEnabled + ",\"graph_enabled\":false}");
    }
}
