package com.ragagent.session.service;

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
import com.ragagent.agenttools.web.WebFetchTool;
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
import com.ragagent.auth.api.WebSearchConfig;
import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.SearchAuth;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.knowledge.api.catalog.ChunkFaqReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeContentWritePort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.chunk.ChunkPageView;
import com.ragagent.knowledge.api.chunk.ChunkRowView;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.wiki.api.WikiPagePort;
import com.ragagent.memory.api.MemoryAccess;
import com.ragagent.memory.api.MemorySearchHit;
import com.ragagent.memory.api.MemorySearchHits;
import com.ragagent.modelruntime.api.Reranker;
import com.ragagent.modelruntime.api.ToolDefinitions;
import com.ragagent.retrieval.api.ChunkFacts;
import com.ragagent.retrieval.api.HybridSearchPort;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.dto.MessageSearchGroupItem;
import com.ragagent.session.dto.MessageSearchResult;
import com.ragagent.websearch.api.ToolPageFetcher;
import com.ragagent.websearch.api.WebSearchExecutor;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * agent 引擎检索工具族的接缝适配。
 *
 * <p>agent/tools 下的工具类走窄 seam（{@code KnowledgeSearchBackend} /
 * {@code GrepChunkSearch} / {@code GraphSearch} / {@code KnowledgeInfoReader} /
 * {@code PagedChunks} / {@code ImageInfoCollector} / {@code ImageEnricher}），
 * 本类把这些 seam 桥到真实服务——每个方法对应一个工具的构造点。</p>
 *
 * <p>装配入口：{@code registerTools}（allowedTools 命中即构造）。</p>
 */
@Component
public class AgentToolBackends {

    static final ObjectMapper JSON = JsonMappers.lenient();


    private final ToolPageFetcher toolPageFetcher;

    private final KnowledgeEntryReadPort entryRead;
    private final ChunkFaqReadPort chunkFaqRead;
    private final KnowledgeContentWritePort contentWrite;
    private final KnowledgeBaseReadPort kbRead;

    /** 知识库检索簇：KB 检索/grep/图谱/chunk 列举等工具后端。 */
    private final AgentToolKbBackends kbBackends;

    /** wiki 工具簇：WikiPages 端口实现与视图转换。 */
    private final AgentToolWikiBackends wikiBackends;
    private final MessageService messageService;
    private final MemoryAccess memorySearch;
    private final WebSearchExecutor webSearchExecutor;
    private final TenantConfigLookup tenantService;
    private final JdbcTemplate jdbc;

    /** 受控 SQL 专用只读模板；未配置 tool 账号时为 null，回落 {@link #jdbc}。 */
    @Autowired(required = false)
    @Qualifier("ragagentToolJdbc")
    private JdbcTemplate toolJdbc;

    public AgentToolBackends(KnowledgeEntryReadPort entryRead, ChunkFaqReadPort chunkFaqRead,
                             KnowledgeContentWritePort contentWrite, KnowledgeBaseReadPort kbRead,
                             HybridSearchPort hybridSearchService, ConversationProperties conversation,
                             MessageService messageService, MemoryAccess memorySearch,
                             WikiPagePort wikiPagePort, WebSearchExecutor webSearchExecutor,
                             TenantConfigLookup tenantService, DataSource dataSource,
                             ToolPageFetcher toolPageFetcher) {
        this.entryRead = entryRead;
        this.chunkFaqRead = chunkFaqRead;
        this.contentWrite = contentWrite;
        this.kbRead = kbRead;
        this.messageService = messageService;
        this.memorySearch = memorySearch;
        this.webSearchExecutor = webSearchExecutor;
        this.toolPageFetcher = toolPageFetcher;
        this.tenantService = tenantService;
        this.jdbc = new JdbcTemplate(dataSource);
        this.kbBackends = new AgentToolKbBackends(entryRead, chunkFaqRead, kbRead,
                hybridSearchService, conversation, jdbc);
        this.wikiBackends = new AgentToolWikiBackends(wikiPagePort);
    }

    /**
     * 工具名 → 工具实例的分发构造（KB 检索族 5 件 + 会话/记忆/DB 3 件）——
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
                    new DatabaseQueryTool(sqlQueryExecutor(), targets, () -> {
                        Long t = TenantContext.currentTenantId();
                        return t == null ? 0L : t;
                    });
            case ToolDefinitions.TOOL_DATA_SCHEMA -> {
                // data_schema 装配：knowledgeCatalog + chunkRepo 两个取数 seam，外加检索范围授权
                DataSchemaTool tool = new DataSchemaTool(dataSchemaKnowledgeLookup(),
                        dataSchemaChunkLister());
                if (targets != null) {
                    tool.withScopeAuthorizer(dataSchemaScopeAuthorizer(targets));
                }
                yield tool;
            }
            case ToolDefinitions.TOOL_DATA_ANALYSIS ->
                // data_analysis 工具构造：三个 seam 的生产实现
                createDataAnalysisTool(targets, sessionId);
            default -> null;
        };
    }

    /**
     * data_analysis 工具的构造面：
     * KnowledgeLoader = GetKnowledgeByIDOnly（无租户过滤，scope 由 WithSearchTargets
     * 把守）；Materializer = FileService.GetFile + 临时文件（扩展名取 file_path）；
     * DuckDB = 进程内共享内存连接。
     */
    private AgentTool createDataAnalysisTool(
            SearchTarget.SearchTargets targets, String sessionId) {
        DataAnalysisTool tool =
                new DataAnalysisTool(
                        knowledgeId -> {
                            KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(knowledgeId);
                            if (k == null) {
                                return null;
                            }
                            return new DataAnalysisTool.KnowledgeData(
                                    k.getId(), k.getKnowledgeBaseId(),
                                    k.getTenantId() == null ? 0L : k.getTenantId(),
                                    k.getFileType(), k.getFilePath());
                        },
                        knowledge -> materializeKnowledgeFile(knowledge),
                        AnalysisDuckDbJdbc.get(),
                        sessionId);
        if (targets != null) {
            tool.withSearchTargets(targets);
        }
        return tool;
    }

    /** 知识文件 → 带正确扩展名的本地临时文件（用后即删）。 */
    private java.nio.file.Path materializeKnowledgeFile(
            DataAnalysisTool.KnowledgeData knowledge) {
        if (knowledge == null || knowledge.filePath() == null || knowledge.filePath().isEmpty()) {
            throw new IllegalArgumentException("knowledge file path is empty");
        }
        byte[] content = contentWrite.readKnowledgeFile(knowledge.tenantId(), knowledge.filePath());
        String path = knowledge.filePath();
        int dot = path.lastIndexOf('.');
        String ext = dot >= 0 ? path.substring(dot) : "";
        try {
            java.nio.file.Path tmp = java.nio.file.Files.createTempFile("data-analysis-", ext);
            java.nio.file.Files.write(tmp, content);
            return tmp;
        } catch (java.io.IOException e) {
            throw new RuntimeException("failed to materialize knowledge file: " + e.getMessage(), e);
        }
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

    public java.util.function.Function<String, ChunkFacts> chunkById() {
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

    /**
     * web 工具的构造面：web_search 收 agent 配置的
     * maxResults/providerID，web_fetch 直构造无参。
     * 租户的 WebSearchConfig 在装配期捕获——执行期从上下文取租户 id，
     * 同一回合内取值等价；tenantId 留在执行期读（==0 拒绝）。
     */
    public AgentTool createWebTool(String toolName,
            int webSearchMaxResults, String webSearchProviderId) {
        return switch (toolName) {
            case ToolDefinitions.TOOL_WEB_SEARCH -> new WebSearchTool(
                    webSearchBackend(), webSearchMaxResults, webSearchProviderId,
                    currentTenantId(), loadTenantWebSearchConfig(),
                    toolPageFetcher);
            case ToolDefinitions.TOOL_WEB_FETCH -> new WebFetchTool(toolPageFetcher);
            default -> null;
        };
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
        return webSearchExecutor::search;
    }


    /**
     * 读租户的联网搜索配置并做有效性归一化：
     * 租户行缺失/无配置 → null（工具侧落 DefaultWebSearchConfig 缺省）。
     * 归一化（applyEffective）：maxResults≤0→10、
     * blacklist null→[]。
     */
    private WebSearchConfig loadTenantWebSearchConfig() {
        Long tid = TenantContext.currentTenantId();
        if (tid == null || tid == 0) {
            return null;
        }
        try {
            JsonNode webSearch = JsonMappers.toJsonNode(tenantService.webSearchConfig(tid));
            if (webSearch == null || webSearch.isNull()) {
                return null;
            }
            WebSearchConfig cfg = JSON.treeToValue(webSearch, WebSearchConfig.class);
            cfg.applyEffective();
            return cfg;
        } catch (RuntimeException | com.fasterxml.jackson.core.JacksonException e) {
            // 租户/配置不可得即走缺省
            return null;
        }
    }

    // search_conversations / search_memory / database_query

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
                                    ? java.time.LocalDate.of(1, 1, 1)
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
                                    ? java.time.LocalDate.of(1, 1, 1)
                                    : it.validFrom().toLocalDate()));
                }
            }
            return new SearchMemoryTool.MemorySearchResultView(r.available(), items);
        };
    }

    // data_schema

    /** data_schema 按 id 取 knowledge（拿 tenant 用）。 */
    public DataSchemaTool.KnowledgeLookup dataSchemaKnowledgeLookup() {
        return knowledgeId -> {
            KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(knowledgeId);
            if (k == null) {
                return null;
            }
            return new DataSchemaTool.KnowledgeView(k.getId(),
                    k.getTenantId() == null ? 0L : k.getTenantId());
        };
    }

    /** 分页取 chunk（先按租户取 knowledge 行）。 */
    public DataSchemaTool.ChunkLister dataSchemaChunkLister() {
        return (knowledgeId, page, pageSize, chunkTypes, enabled) -> {
            KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(knowledgeId);
            long tenant = k == null || k.getTenantId() == null ? 0L : k.getTenantId();
            int offset = Math.max(page - 1, 0) * Math.max(pageSize, 0);
            ChunkPageView p = chunkFaqRead.listPagedChunksByKnowledgeId(
                    tenant, knowledgeId, offset, pageSize, chunkTypes, null,
                    "", "", "", "", enabled);
            List<DataSchemaTool.ChunkView> out = new ArrayList<>();
            for (ChunkRowView c : p.items()) {
                out.add(new DataSchemaTool.ChunkView(nz(c.getChunkType()), c.getContent()));
            }
            return out;
        };
    }

    /** scopeEnforced 时的授权器。 */
    public DataSchemaTool.ScopeAuthorizer dataSchemaScopeAuthorizer(
            SearchTarget.SearchTargets targets) {
        return knowledgeId -> {
            SearchAuth.KnowledgeView scoped = SearchAuth.authorizeKnowledgeInSearchTargets(
                    targets, knowledgeId, DocChunkAssembler.asScopeReader(knowledgeInfoReader()));
            KnowledgeRowView k = entryRead.getKnowledgeByIdOnly(scoped.id());
            return new DataSchemaTool.KnowledgeView(scoped.id(),
                    k == null || k.getTenantId() == null ? 0L : k.getTenantId());
        };
    }

    /** 受控 SQL 的只读执行：连接级 READ ONLY + statement timeout，防写与长查询。 */
    private static final int SQL_TIMEOUT_SECONDS = 10;

    /** 执行受控 SQL 并遍历结果行（值类型约定见 seam 文档）。 */
    public DatabaseQueryTool.SqlQueryExecutor sqlQueryExecutor() {
        return this::executeSecuredSql;
    }

    private DatabaseQueryTool.QueryResult executeSecuredSql(String securedSql) {
        JdbcTemplate queryJdbc = toolJdbc != null ? toolJdbc : jdbc;
        return queryJdbc.execute((ConnectionCallback<DatabaseQueryTool.QueryResult>) connection -> {
            boolean wasReadOnly = connection.isReadOnly();
            try {
                // 只读事务：即使 SqlGuard 漏掉写语义，数据库也会拒绝（PG 会下发会话级只读特征）。
                if (!wasReadOnly) {
                    connection.setReadOnly(true);
                }
                try (Statement statement = connection.createStatement()) {
                    statement.setQueryTimeout(SQL_TIMEOUT_SECONDS);
                    try (ResultSet rs = statement.executeQuery(securedSql)) {
                        java.sql.ResultSetMetaData md = rs.getMetaData();
                        int n = md.getColumnCount();
                        List<String> columns = new ArrayList<>(n);
                        for (int i = 1; i <= n; i++) {
                            columns.add(md.getColumnLabel(i));
                        }
                        List<List<Object>> rows = new ArrayList<>();
                        while (rs.next()) {
                            List<Object> row = new ArrayList<>(n);
                            for (int i = 1; i <= n; i++) {
                                row.add(coerceSqlValue(rs.getObject(i)));
                            }
                            rows.add(row);
                        }
                        return new DatabaseQueryTool.QueryResult(columns, rows);
                    }
                }
            } finally {
                // 归还前恢复，避免只读标记污染连接池里的下一位借用者。
                if (!wasReadOnly) {
                    connection.setReadOnly(false);
                }
            }
        });
    }

    /**
     * SQL 结果值的类型收敛：文本→String、整型→Long、浮点→Double、数值→BigDecimal、布尔→Boolean；
     * uuid/时间类型统一 toString（与既有线格式一致）。
     */
    private static Object coerceSqlValue(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Integer || v instanceof Short || v instanceof Byte) {
            return ((Number) v).longValue();
        }
        if (v instanceof byte[] b) {
            return new String(b, java.nio.charset.StandardCharsets.UTF_8);
        }
        if (v instanceof java.util.UUID || v instanceof java.sql.Timestamp
                || v instanceof java.sql.Date || v instanceof java.sql.Time) {
            return v.toString();
        }
        return v;
    }

    // knowledge_search






    // grep_chunks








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

    // list_knowledge_chunks / get_document_info / wiki_read_source_doc 共享面






    // query_knowledge_graph



    // 映射辅助



}
