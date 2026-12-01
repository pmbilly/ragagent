package com.ragagent.session.service.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentengine.api.AgentTool;
import com.ragagent.agenttools.api.DocChunkAssembler;
import com.ragagent.agenttools.datasource.AnalysisDuckDbJdbc;
import com.ragagent.agenttools.datasource.DataAnalysisTool;
import com.ragagent.agenttools.datasource.DataSchemaTool;
import com.ragagent.agenttools.knowledge.GetDocumentInfoTool;
import com.ragagent.agenttools.knowledge.GrepChunksTool;
import com.ragagent.agenttools.knowledge.KnowledgeSearchTool;
import com.ragagent.agenttools.knowledge.ListKnowledgeChunksTool;
import com.ragagent.agenttools.knowledge.QueryKnowledgeGraphTool;
import com.ragagent.agenttools.knowledge.SearchConversationsTool;
import com.ragagent.agenttools.knowledge.SearchMemoryTool;
import com.ragagent.agenttools.sql.DatabaseQueryTool;
import com.ragagent.agenttools.web.WebSearchTool;
import com.ragagent.agenttools.wiki.WikiDeletePageTool;
import com.ragagent.agenttools.wiki.WikiFlagIssueTool;
import com.ragagent.agenttools.wiki.WikiPages;
import com.ragagent.agenttools.wiki.WikiReadIssueTool;
import com.ragagent.agenttools.wiki.WikiReadPageTool;
import com.ragagent.agenttools.wiki.WikiReadSourceDocTool;
import com.ragagent.agenttools.wiki.WikiRenamePageTool;
import com.ragagent.agenttools.wiki.WikiReplaceTextTool;
import com.ragagent.agenttools.wiki.WikiRouteResolver;
import com.ragagent.agenttools.wiki.WikiScope;
import com.ragagent.agenttools.wiki.WikiSearchTool;
import com.ragagent.agenttools.wiki.WikiUpdateIssueTool;
import com.ragagent.agenttools.wiki.WikiWritePageTool;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.SearchAuth;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.memory.api.MemoryAccess;
import com.ragagent.memory.api.MemorySearchHit;
import com.ragagent.memory.api.MemorySearchHits;
import com.ragagent.modelruntime.api.Reranker;
import com.ragagent.modelruntime.api.ToolDefinitions;
import com.ragagent.retrieval.api.ChunkFacts;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.dto.MessageSearchGroupItem;
import com.ragagent.session.dto.MessageSearchResult;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

/**
 * agent 引擎检索工具族的接缝适配（工具分发与工具族组合）。
 *
 * <p>agent/tools 下的工具类走窄 seam（{@code KnowledgeSearchBackend} /
 * {@code GrepChunkSearch} / {@code GraphSearch} / {@code KnowledgeInfoReader} /
 * {@code PagedChunks} / {@code ImageInfoCollector} / {@code ImageEnricher}），
 * 本类把这些 seam 桥到真实服务——每个方法对应一个工具的构造点。</p>
 *
 * <p>工具族按簇拆为内聚协作者：KB 检索在 {@link AgentToolKbBackends}、wiki 在
 * {@link AgentToolWikiBackends}、data_schema/data_analysis/受控 SQL 在
 * {@link AgentToolDataBackends}、web 在 {@link AgentToolWebBackends}；本类只保留
 * allowedTools 分发、工具族组合与会话/记忆两件工具。</p>
 */
@Component
public class AgentToolBackends {

    static final ObjectMapper JSON = JsonMappers.lenient();

    /** 知识库检索簇：KB 检索/grep/图谱/chunk 列举等工具后端。 */
    private final AgentToolKbBackends kbBackends;

    /** wiki 工具簇：WikiPages 端口实现与视图转换。 */
    private final AgentToolWikiBackends wikiBackends;

    /** data_* 工具簇：data_schema 取数、data_analysis 装载/物化与受控 SQL。 */
    private final AgentToolDataBackends dataBackends;

    /** web 工具簇：web_search / web_fetch 构造与执行后端。 */
    private final AgentToolWebBackends webBackends;

    private final MessageService messageService;
    private final MemoryAccess memorySearch;

    public AgentToolBackends(AgentToolKbBackends kbBackends,
                             AgentToolWikiBackends wikiBackends,
                             AgentToolDataBackends dataBackends,
                             AgentToolWebBackends webBackends,
                             MessageService messageService,
                             MemoryAccess memorySearch) {
        this.kbBackends = kbBackends;
        this.wikiBackends = wikiBackends;
        this.dataBackends = dataBackends;
        this.webBackends = webBackends;
        this.messageService = messageService;
        this.memorySearch = memorySearch;
    }

    /**
     * 工具名 → 工具实例的分发构造（KB 检索族 5 件 + 会话/记忆/DB/data 5 件）——
     * allowedTools 命中即构造。非本族名返回 {@code null}（调用方照旧记 "Unknown tool"）。
     *
     * @param ownerId   search_conversations 的 owner（引擎装配期从调用方身份捕获）
     * @param sessionId 当前会话（工具用于剔除本轮会话自身）
     */
    public AgentTool createTool(String toolName,
            SearchTarget.SearchTargets targets, Reranker rerankModel,
            String ownerId, String sessionId) {
        return createTool(toolName, targets, rerankModel, ownerId, sessionId, searchConfig());
    }

    /** 请求级有效检索配置入口；旧签名保留给既有工具装配测试与调用方。 */
    public AgentTool createTool(String toolName,
            SearchTarget.SearchTargets targets, Reranker rerankModel,
            String ownerId, String sessionId, KnowledgeSearchTool.SearchConfig retrievalConfig) {
        return switch (toolName) {
            case ToolDefinitions.TOOL_KNOWLEDGE_SEARCH ->
                    new KnowledgeSearchTool(knowledgeSearchBackend(), chunkInfoBackend(),
                            imageEnricher(), rerankerModel(rerankModel), targets, retrievalConfig);
            case ToolDefinitions.TOOL_GREP_CHUNKS ->
                    new GrepChunksTool(grepChunkSearch(), targets);
            case ToolDefinitions.TOOL_LIST_KNOWLEDGE_CHUNKS ->
                    new ListKnowledgeChunksTool(knowledgeInfoReader(),
                            chunkById(), pagedChunks(), imageInfoCollector(), targets);
            case ToolDefinitions.TOOL_QUERY_KNOWLEDGE_GRAPH ->
                    new QueryKnowledgeGraphTool(graphSearch(), targets,
                            DocChunkAssembler.asScopeReader(knowledgeInfoReader()));
            case ToolDefinitions.TOOL_GET_DOCUMENT_INFO ->
                    new GetDocumentInfoTool(knowledgeInfoReader(),
                            chunkById(), pagedChunks(), targets);
            case ToolDefinitions.TOOL_SEARCH_CONVERSATIONS ->
                    new SearchConversationsTool(conversationSearch(), ownerId, sessionId);
            case ToolDefinitions.TOOL_SEARCH_MEMORY ->
                    new SearchMemoryTool(memorySearch());
            case ToolDefinitions.TOOL_DATABASE_QUERY ->
                    new DatabaseQueryTool(dataBackends.sqlQueryExecutor(), targets, () -> {
                        Long t = TenantContext.currentTenantId();
                        return t == null ? 0L : t;
                    });
            case ToolDefinitions.TOOL_DATA_SCHEMA -> {
                // data_schema 装配：knowledgeCatalog + chunkRepo 两个取数 seam，外加检索范围授权
                DataSchemaTool tool = new DataSchemaTool(dataBackends.dataSchemaKnowledgeLookup(),
                        dataBackends.dataSchemaChunkLister());
                if (targets != null) {
                    tool.withScopeAuthorizer(dataBackends.dataSchemaScopeAuthorizer(targets));
                }
                yield tool;
            }
            case ToolDefinitions.TOOL_DATA_ANALYSIS ->
                // data_analysis 工具构造：两个取数 seam + 进程内共享 DuckDB 连接
                createDataAnalysisTool(targets, sessionId);
            default -> null;
        };
    }

    /** data_analysis 的构造面：装载/物化 seam 来自 data 簇，DuckDB 为进程内共享内存连接。 */
    private AgentTool createDataAnalysisTool(
            SearchTarget.SearchTargets targets, String sessionId) {
        DataAnalysisTool tool = new DataAnalysisTool(
                dataBackends.dataAnalysisKnowledgeLoader(),
                dataBackends.knowledgeFileMaterializer(),
                AnalysisDuckDbJdbc.get(),
                sessionId);
        if (targets != null) {
            tool.withSearchTargets(targets);
        }
        return tool;
    }

    /** wiki 工具簇的薄委托（实现见同包 {@link AgentToolWikiBackends}）。 */
    public WikiPages wikiPages() {
        return wikiBackends.wikiPages();
    }

    /** 空串兜底（门面与 KB 检索簇共用；簇内按类名引用）。 */
    static String nz(String v) {
        return v == null ? "" : v;
    }

    // ── 知识库检索簇的薄委托（实现见同包 AgentToolKbBackends） ──────

    public KnowledgeSearchTool.SearchConfig searchConfig() {
        return kbBackends.searchConfig();
    }

    public KnowledgeSearchTool.KnowledgeSearchBackend knowledgeSearchBackend() {
        return kbBackends.knowledgeSearchBackend();
    }

    public KnowledgeSearchTool.ChunkInfoBackend chunkInfoBackend() {
        return kbBackends.chunkInfoBackend();
    }

    public KnowledgeSearchTool.ImageEnricher imageEnricher() {
        return kbBackends.imageEnricher();
    }

    public static KnowledgeSearchTool.RerankerModel rerankerModel(Reranker reranker) {
        return AgentToolKbBackends.rerankerModel(reranker);
    }

    public GrepChunksTool.GrepChunkSearch grepChunkSearch() {
        return kbBackends.grepChunkSearch();
    }

    public DocChunkAssembler.KnowledgeInfoReader knowledgeInfoReader() {
        return kbBackends.knowledgeInfoReader();
    }

    public Function<String, ChunkFacts> chunkById() {
        return kbBackends.chunkById();
    }

    public DocChunkAssembler.PagedChunks pagedChunks() {
        return kbBackends.pagedChunks();
    }

    public DocChunkAssembler.ImageInfoCollector imageInfoCollector() {
        return kbBackends.imageInfoCollector();
    }

    public QueryKnowledgeGraphTool.GraphSearch graphSearch() {
        return kbBackends.graphSearch();
    }

    // wiki 工具族 10 件

    /**
     * wiki 工具的构造面。{@code scopes} 只给 wiki_read_page /
     * wiki_search（刻意不对称：其余八件只收扁平 kbIds 作为 KB 级范围，
     * 按设计不带 doc/tag 窄化）。
     *
     * @param routes 请求级共享的 slug→KB 路由记忆（一个引擎一个实例）
     */
    public AgentTool createWikiTool(String toolName,
            SearchTarget.SearchTargets targets, List<WikiScope> scopes,
            List<String> wikiKbIds, WikiRouteResolver routes) {
        WikiPages pages = wikiBackends.wikiPages();
        SearchAuth.KnowledgeScopeReader scopeReader =
                DocChunkAssembler.asScopeReader(knowledgeInfoReader());
        return switch (toolName) {
            case ToolDefinitions.TOOL_WIKI_READ_PAGE ->
                    new WikiReadPageTool(pages, scopeReader, scopes, routes);
            case ToolDefinitions.TOOL_WIKI_SEARCH ->
                    new WikiSearchTool(pages, scopeReader, scopes, routes);
            case ToolDefinitions.TOOL_WIKI_READ_SOURCE_DOC ->
                    // 不碰 wiki 服务，只用 chunk 面
                    new WikiReadSourceDocTool(knowledgeInfoReader(), pagedChunks(),
                            imageInfoCollector(), targets);
            case ToolDefinitions.TOOL_WIKI_FLAG_ISSUE ->
                    new WikiFlagIssueTool(pages, wikiKbIds, routes)
                            .withKnowledgeScope(scopeReader, targets);
            case ToolDefinitions.TOOL_WIKI_READ_ISSUE ->
                    new WikiReadIssueTool(pages, wikiKbIds);
            case ToolDefinitions.TOOL_WIKI_UPDATE_ISSUE ->
                    new WikiUpdateIssueTool(pages, wikiKbIds);
            case ToolDefinitions.TOOL_WIKI_WRITE_PAGE ->
                    new WikiWritePageTool(pages, wikiKbIds, scopeReader, routes)
                            .withSearchTargets(targets);
            case ToolDefinitions.TOOL_WIKI_REPLACE_TEXT ->
                    new WikiReplaceTextTool(pages, wikiKbIds, scopeReader, routes)
                            .withSearchTargets(targets);
            case ToolDefinitions.TOOL_WIKI_RENAME_PAGE ->
                    new WikiRenamePageTool(pages, wikiKbIds, routes);
            case ToolDefinitions.TOOL_WIKI_DELETE_PAGE ->
                    new WikiDeletePageTool(pages, wikiKbIds, routes);
            default -> null;
        };
    }

    // web_search / web_fetch

    /** web 工具构造（实现见同包 {@link AgentToolWebBackends}）。 */
    public AgentTool createWebTool(String toolName,
            int webSearchMaxResults, String webSearchProviderId) {
        return webBackends.createWebTool(toolName, webSearchMaxResults, webSearchProviderId);
    }

    /** 执行期租户读取（engine 线程已 replay）。 */
    public static LongSupplier currentTenantId() {
        return () -> {
            Long t = TenantContext.currentTenantId();
            return t == null ? 0L : t;
        };
    }

    /** 执行后端：委托引擎侧执行端口（请求→执行配置的转换在 websearch 域适配器）。 */
    public WebSearchTool.WebSearchBackend webSearchBackend() {
        return webBackends.webSearchBackend();
    }

    // search_conversations / search_memory

    /** search_conversations 取数：走 {@code messageService.searchMessages}（hybrid、owner 显式）。 */
    public SearchConversationsTool.ConversationSearch conversationSearch() {
        return (query, limit, ownerId) -> {
            MessageSearchResult r = messageService.searchMessages(
                    query, MessageService.MODE_HYBRID, limit, null,
                    ownerId == null || ownerId.isEmpty() ? null : ownerId);
            List<SearchConversationsTool.ExchangeView> out = new ArrayList<>();
            if (r != null && r.getItems() != null) {
                for (MessageSearchGroupItem item : r.getItems()) {
                    out.add(new SearchConversationsTool.ExchangeView(
                            nz(item.getSessionId()), nz(item.getSessionTitle()),
                            item.getCreatedAt() == null
                                    ? LocalDate.of(1, 1, 1)
                                    : item.getCreatedAt().toLocalDate(),
                            nz(item.getQueryContent()), nz(item.getAnswerContent())));
                }
            }
            return out;
        };
    }

    /** search_memory 取数：走 L1 查找端口（条目载荷经 memory 域适配器映射）。 */
    public SearchMemoryTool.MemorySearch memorySearch() {
        return (query, limit) -> {
            MemorySearchHits r = memorySearch.search(query, limit);
            if (r == null) {
                return new SearchMemoryTool.MemorySearchResultView(false, List.of());
            }
            List<SearchMemoryTool.MemoryItemView> items = new ArrayList<>();
            if (r.items() != null) {
                for (MemorySearchHit it : r.items()) {
                    items.add(new SearchMemoryTool.MemoryItemView(nz(it.kind()),
                            nz(it.topic()), nz(it.content()),
                            it.validFrom() == null
                                    ? LocalDate.of(1, 1, 1)
                                    : it.validFrom().toLocalDate()));
                }
            }
            return new SearchMemoryTool.MemorySearchResultView(r.available(), items);
        };
    }

    // database_query

    /** 受控 SQL 执行（实现见同包 {@link AgentToolDataBackends}）。 */
    public DatabaseQueryTool.SqlQueryExecutor sqlQueryExecutor() {
        return dataBackends.sqlQueryExecutor();
    }

    static JsonNode readJson(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            return JSON.readTree(raw);
        } catch (Exception e) {
            return null;
        }
    }
}
