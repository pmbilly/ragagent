package com.ragagent.knowledge.wiki.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.framework.persistence.PgJsonTypeHandler;
import com.ragagent.knowledge.wiki.api.WikiIndexEntry;
import com.ragagent.knowledge.wiki.domain.SourceRefNeedle;
import com.ragagent.knowledge.wiki.domain.WikiPage;
import com.ragagent.knowledge.wiki.domain.WikiStringListTypeHandler;
import com.ragagent.knowledge.wiki.domain.page.WikiPageListRequest;
import com.ragagent.knowledge.wiki.domain.page.WikiPageLite;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * wiki_pages 仓储语句（{@link com.ragagent.knowledge.wiki.repository.WikiPageRepository} 的配套 SQL）。
 *
 * <p>落库隐式行为清单：</p>
 * <ul>
 *   <li><b>软删除</b>：本接口每条读写 SQL <b>显式写出</b> {@code deleted_at IS NULL}
 *       过滤（不用 @TableLogic）。</li>
 *   <li><b>默认排序</b>：{@code listByType → updated_at DESC}、
 *       {@code listAll → page_type ASC, title ASC}、
 *       {@code listPagesCursor → id ASC}、{@code listRevisions → version DESC}、
 *       {@code listIssues → created_at DESC}。全部显式出现在 SQL 里。</li>
 *   <li><b>零值省略</b>：更新走「显式列 SET」绕开零值省略
 *       ——见 {@link #updateWithVersion} / {@link #updateMeta} /
 *       {@link #updateAutoLinkedContent}。</li>
 *   <li><b>jsonb 列</b>：字符串数组走 {@link WikiStringListTypeHandler}，
 *       page_metadata 走 {@link PgJsonTypeHandler}。</li>
 * </ul>
 *
 * <p><b>方言分支</b>（方言探测 / 目录优先排序 / 空入链判定 / 规范化标题表达式）：</p>
 * <ul>
 *   <li>排序用的"有目录的排前面"表达式在 PG 是 {@code jsonb_array_length}——
 *       测试库 H2 由 {@code TestSchema} 注册同名 ALIAS，因此<b>同一条 SQL 两边都能跑</b>；
 *       见 {@link #categoryRankOrder}。</li>
 *   <li>category_path 相等比较、source_refs 包含、全文检索三处用 MyBatis 的
 *       {@code <choose>} 按 {@code postgres} 参数分叉（不做多方法复制，避免谓词漂移）。</li>
 * </ul>
 */
@Mapper
public interface WikiPageMapper extends BaseMapper<WikiPage> {

    /**
     * 目录优先排序表达式：有目录的页面（
     * category_path 非空）排前，散落的根页面排后。侧边栏是 IDE 式树，分页发生在
     * 数据库侧，因此必须让"带目录的"先返回，否则前端根本不知道该目录藏在后面几页。
     *
     * <p>PG 用 {@code jsonb_array_length}；H2 在测试期注册同名 ALIAS
     * （{@code TestSchema}），故这里是单一表达式。测试库用 VARCHAR 承载 jsonb，
     * ALIAS 直接解析文本。</p>
     */
    String categoryRankOrder =
            "CASE WHEN COALESCE(jsonb_array_length(category_path), 0) > 0 THEN 0 ELSE 1 END ASC";

    WikiPage selectLiveById(@Param("id") long id);

    /** 按 (kb, slug) 取活跃页面。 */
    WikiPage selectLiveBySlug(@Param("kbId") long kbId, @Param("slug") String slug);

    /**
     * 带乐观锁更新的写入列集。
     *
     * <p>刻意走显式列映射（而非按实体零值省略字段的更新）以便清空字段也能落库：
     * 零值字段会被跳过，"清空 summary" 曾经静默不生效。列集覆盖
     * UpdatePage 会改的每一列，因此不需要补一次 UpdateMeta。</p>
     *
     * <p>失败（0 行）时调用方负责把 version 还原，保证调用方看不到"没落库却涨了版本"。</p>
     */
    int updateWithVersion(@Param("page") WikiPage page, @Param("expectedVersion") int expectedVersion);

    /** 活跃行计数：区分"不存在"与"版本冲突" */
    long countLiveById(@Param("id") long id);

    /**
     * 只重写 content / out_links /
     * updated_at，<b>不碰 version</b>。用于机器侧链接标记（交叉链接注入、死链清理），
     * 否则首次摄取完成的页面会因为后处理加了个 {@code [[...]]} 包装就跳到 v2。
     */
    int updateAutoLinkedContent(WikiPage page);

    /**
     * 刷新记账 / 溯源字段，<b>不递增 version</b>。
     * 版本语义上的"内容"是用户可见正文（title/content/summary/page_type/status）；
     * 其余（链接、来源引用、chunk 引用、page_metadata）都算记账。
     */
    int updateMeta(WikiPage page);

    /**
     * 页面列表查询。过滤条件与 {@link #countList} <b>必须逐条保持同步</b>
     * （这里拆成两条语句，改一处必须改两处）。
     *
     * @param pageTypes          已切分好的类型列表（空 = 不过滤）
     * @param categoryPathEncoded 非空时按目录路径精确过滤；编码格式 = Jackson 紧凑 JSON 数组
     * @param sortColumn         已白名单化的排序列名（见 WikiPageRepository.localizeSortColumn）
     * @param sortDirection      "ASC" / "DESC"
     * @param wikiPathSort       是否走 wiki_path 专用排序（目录优先 + sort_order + title 兜底）
     */
    List<WikiPage> list(@Param("req") WikiPageListRequest req,
                        @Param("pageTypes") List<String> pageTypes,
                        @Param("categoryPathEncoded") String categoryPathEncoded,
                        @Param("queryLike") String queryLike,
                        @Param("postgres") boolean postgres,
                        @Param("sortColumn") String sortColumn,
                        @Param("sortDirection") String sortDirection,
                        @Param("wikiPathSort") boolean wikiPathSort,
                        @Param("limit") int limit,
                        @Param("offset") int offset);

    /** 与 {@link #list} 完全相同的谓词（改一处必须改两处），只换成 COUNT。 */
    long countList(@Param("req") WikiPageListRequest req,
                   @Param("pageTypes") List<String> pageTypes,
                   @Param("categoryPathEncoded") String categoryPathEncoded,
                   @Param("queryLike") String queryLike,
                   @Param("postgres") boolean postgres);

    /** 库内该类型全部页面，updated_at DESC */
    List<WikiPage> listByType(@Param("kbId") long kbId, @Param("pageType") String pageType);

    // ── WikiIndexEntry 投影 ──

    List<WikiIndexEntry> listByTypeLight(@Param("kbId") long kbId,
                                         @Param("pageType") String pageType,
                                         @Param("archived") String archived,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);

    /** {@link #listByTypeLight} 的计数分支，谓词同上 */
    long countByTypeLight(@Param("kbId") long kbId,
                          @Param("pageType") String pageType,
                          @Param("archived") String archived);

    /** 只投影 slug/title/summary，updated_at DESC */
    List<WikiIndexEntry> listByTypeRecent(@Param("kbId") long kbId,
                                          @Param("pageType") String pageType,
                                          @Param("archived") String archived,
                                          @Param("limit") int limit);

    // ── WikiPageLite 投影 ──

    List<WikiPageLite> listLiteBySlugs(@Param("kbId") long kbId, @Param("slugs") List<String> slugs);

    /**
     * 按"去空白 + 小写"后的标题批量匹配。
     *
     * <p>{@code normExpr} 是方言化的"去空白 + 小写"表达式：PG 用 POSIX
     * {@code [[:space:]]}，
     * H2 用 Java 正则 {@code \s}（H2 的 REGEXP_REPLACE 走 JVM 正则，不认 POSIX 括号类）。
     * 该表达式是<b>编译期常量</b>，不含用户输入，故可安全注入。</p>
     */
    List<WikiPageLite> findPagesByNormalizedTitles(@Param("kbId") long kbId,
                                                   @Param("pageType") String pageType,
                                                   @Param("archived") String archived,
                                                   @Param("normExpr") String normExpr,
                                                   @Param("identities") List<String> identities,
                                                   @Param("limit") int limit);

    // ── source_refs 相关（两种存储形式："id" 与 "id|title"） ──

    /**
     * 按 source_refs 包含匹配页面。
     *
     * <p>PG 分支走 {@code jsonb_path_ops} 的 GIN 包含索引（idx_wiki_pages_source_refs）；
     * 非 PG 分支（H2）没有 {@code @>} 运算符，退化为对 JSON 文本的 LIKE——两者对
     * "source_refs 里是否含该 id"的判定一致，代价是测试库上不走索引。</p>
     *
     * <p>legacy 前缀分支（"id|title"）两侧都用 LIKE。</p>
     */
    List<WikiPage> listBySourceRef(@Param("kbId") long kbId,
                                   @Param("postgres") boolean postgres,
                                   @Param("needle") String needle,
                                   @Param("needleLike") String needleLike,
                                   @Param("prefixLike") String prefixLike);

    /** 同一谓词，投影到单列 slug */
    List<String> listSlugsBySourceRef(@Param("kbId") long kbId,
                                      @Param("postgres") boolean postgres,
                                      @Param("needle") String needle,
                                      @Param("needleLike") String needleLike,
                                      @Param("prefixLike") String prefixLike);

    /**
     * 按 knowledge id 取摘要的 sql 行载体。
     * source_refs 走 TypeHandler 回读为字符串列表。
     */
    class SummaryRow {
        private String content = "";
        private List<String> sourceRefs = new java.util.ArrayList<>();

        public String getContent() { return content; }
        public void setContent(String v) { this.content = v == null ? "" : v; }

        public List<String> getSourceRefs() { return sourceRefs; }
        public void setSourceRefs(List<String> v) {
            this.sourceRefs = v == null ? new java.util.ArrayList<>() : v;
        }
    }

    List<SummaryRow> listSummariesByKnowledgeIDs(
            @Param("kbId") long kbId,
            @Param("summaryType") String summaryType,
            @Param("archived") String archived,
            @Param("postgres") boolean postgres,
            @Param("needles") List<SourceRefNeedle> needles);

    // ── 存在性 / slug 集合 ──

    /** 存在性判定：只有"非归档的活跃 slug"才算 true */
    List<String> selectLiveSlugs(@Param("kbId") long kbId,
                                 @Param("archived") String archived,
                                 @Param("slugs") List<String> slugs);

    /** 全部活跃 slug。 */
    List<String> selectAllLiveSlugs(@Param("kbId") long kbId, @Param("archived") String archived);

    /**
     * 按 id ASC 的游标分页，
     * <b>排除 archived</b>；limit 夹在 [1, 500] 由 repository 负责。
     */
    List<WikiPage> listPagesCursor(@Param("kbId") long kbId,
                                   @Param("archived") String archived,
                                   @Param("cursor") Long cursor,
                                   @Param("limit") int limit);

    // ── 目录 / 统计 ──

    /** 全部非归档页面，page_type ASC, title ASC */
    List<WikiPage> listAll(@Param("kbId") long kbId, @Param("archived") String archived);

    /** 按 folder_id 集合取整页（用于子树重算） */
    List<WikiPage> listPagesByFolderIds(@Param("kbId") long kbId,
                                        @Param("folderIds") List<Long> folderIds);

    /**
     * 跨知识库取最近更新的
     * 用户可见页面，用于给只有 wiki 的知识库生成兜底推荐问题。
     * <b>排除 index 页与归档页</b>，只取 published 且 title 非空。
     */
    List<WikiPage> listRecentForSuggestions(@Param("tenantId") long tenantId,
                                            @Param("kbIds") List<Long> kbIds,
                                            @Param("indexType") String indexType,
                                            @Param("published") String published,
                                            @Param("limit") int limit);

    /** 非归档，按 page_type 分组计数 */
    List<TypeCount> countByType(@Param("kbId") long kbId, @Param("archived") String archived);

    /** CountByType 的行载体 */
    class TypeCount {
        private String pageType = "";
        private long count;

        public String getPageType() { return pageType; }
        public void setPageType(String v) { this.pageType = v == null ? "" : v; }

        public long getCount() { return count; }
        public void setCount(long v) { this.count = v; }
    }

    /**
     * 统计没有入链的页面，<b>排除归档页</b>，
     * 并排除 index 页（它天然是根页面）。
     *
     * <p>入链为空的判定统一写成
     * {@code (in_links IS NULL OR CAST(in_links AS VARCHAR) = '[]')}：
     * PG 下 jsonb → varchar 对空数组给出 {@code []}，与按 jsonb 相等判定的结果一致
     * （jsonb 字面量 {@code null} 不算空）；H2 下该 CAST 是恒等变换，
     * 而 {@link WikiStringListTypeHandler} 对空列表写出的正是 {@code []}。</p>
     */
    long countOrphans(@Param("kbId") long kbId,
                      @Param("archived") String archived,
                      @Param("indexType") String indexType);

    /** 某文件夹下直接挂的活跃页面数（排除归档） */
    long countPagesInFolder(@Param("kbId") long kbId,
                            @Param("folderId") long folderId,
                            @Param("archived") String archived);

    /** CountPagesByFolder 的行载体（folder_id 为空串表示 wiki 根） */
    class FolderCount {
        private Long folderId = 0L;
        private long count;

        public Long getFolderId() { return folderId; }
        public void setFolderId(Long v) { this.folderId = v == null ? 0L : v; }

        public long getCount() { return count; }
        public void setCount(long v) { this.count = v; }
    }

    /** 按 folder_id 分组的活跃页面数 */
    List<FolderCount> countPagesByFolder(@Param("kbId") long kbId,
                                         @Param("archived") String archived,
                                         @Param("pageTypes") List<String> pageTypes);

    // ── 全文检索 ──

    /**
     * 全文检索。按命中位置排序，相关度从高到低：
     * <pre>
     *   title 命中 → 4（用户打的就是页面名，最直白的意图）
     *   slug  命中 → 3（类 URL 标识，直接跳转）
     *   summary 命中 → 2（作者写的短摘要）
     *   content 命中 → 1（正文提及——常把只是顺带提到检索词的无关页面顶上来）
     * </pre>
     * 没有这个排序时，在 4 万页的 wiki 上搜"王新"会看到"华为"或"Index"排在真正的
     * 王新页面前面，只因为它们在正文里提到过且更新更近。updated_at 仍是同档内的
     * 稳定 tiebreaker。
     *
     * <p>PG 用 {@code ~*}（大小写不敏感 POSIX 正则）；H2 没有该运算符，
     * 用 {@code REGEXP_LIKE(col, ?, 'i')} 表达同一语义
     * （H2 的 REGEXP_LIKE 走 JVM 正则，flags 'i' = 大小写不敏感）。</p>
     */
    List<WikiPage> search(@Param("kbId") long kbId,
                          @Param("query") String query,
                          @Param("archived") String archived,
                          @Param("postgres") boolean postgres,
                          @Param("limit") int limit);

    /** 依赖 pg_trgm 三元组相似度；非 PG 方言下跑不起来 */
    List<WikiPageLite> findSimilarPages(@Param("kbId") long kbId,
                                        @Param("query") String query,
                                        @Param("archived") String archived,
                                        @Param("pageTypes") List<String> pageTypes,
                                        @Param("limit") int limit);

    // ── 软删除 ──

    /** 按 (kb, slug) 软删除，0 行 = not found */
    int softDeleteBySlug(@Param("kbId") long kbId, @Param("slug") String slug,
                         @Param("deletedAt") OffsetDateTime deletedAt);

    /** 按 id 软删除。 */
    int softDeleteById(@Param("id") long id, @Param("deletedAt") OffsetDateTime deletedAt);

}
