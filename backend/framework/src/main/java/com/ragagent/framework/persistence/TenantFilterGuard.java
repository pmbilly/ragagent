package com.ragagent.framework.persistence;

import com.baomidou.mybatisplus.core.exceptions.MybatisPlusException;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import java.util.Set;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 租户过滤缺失<b>探测</b>（租户过滤单点化评估的 Step 2，fail-loud 路线）。
 *
 * <p>背景：手工租户条件散落各仓储，漏写一处就是数据面越权（曾有技能读全表跨租户可见的实证）。
 * 与 TenantLineInnerInterceptor（SQL 级自动改写）相比，本类<b>不改写 SQL</b>，
 * 只检查「注册表的表在 SELECT 主查询里是否出现 {@code tenant_id} 谓词」，缺失按模式处置。
 * 这样避开了 TenantLine 的三个硬伤：与 {@code tenant_id IS NULL = 平台内置}
 * 的语义冲突、方言 SQL 解析失败即炸、ignore 表清单维护。</p>
 *
 * <p><b>三档模式</b>（{@code ragagent.persistence.tenant-filter-guard}，默认 enforce）：
 * {@code off} 关闭；{@code alert} 只告警（盘面用）；{@code enforce} 抛
 * {@link MybatisPlusException}——已完成逐表定性（73 条存量语句归入
 * {@link #ALLOWED_STATEMENTS}），默认档为 enforce；未登记的新增
 * 无租户谓词查询会在执行期直接红。</p>
 *
 * <p><b>v1 边界（刻意从窄，减少告警噪音）</b>：只查 SELECT 主 from-item 表（「读全表」型越权是主攻面），
 * JOIN 的次表与 UNION 分支不查；WHERE 判定按渲染串包含
 * {@code tenant_id}（子查询里出现也算过——宁漏勿误）；方言/动态 SQL 解析失败放行
 * （同 {@link FullTableWriteGuard} 的 fail-open）。这些边界收窄都登记在本注释里，
 * 收紧时改这里。</p>
 *
 * <p><b>表注册表</b>：与 {@code migrations/versioned} 中带 {@code tenant_id} 的 48 张表一一对应
 * （含共享目录表 {@code skills}、{@code models} 与全局身份表 {@code users} 的 home 语义查询）。
 * 新增带租户列的表时同步维护；{@code scripts/check-tenant-table-classification.py}
 * 会与表分类清单双向对账，只改一边即红。</p>
 *
 * <p><b>system 作用域</b>：显式系统通道（{@code @IgnoreTenant} / {@code TenantSystemScope}）
 * 内的 SQL 不带租户谓词是设计语义，本守卫直接跳过；普通请求仍逐条探测。</p>
 *
 * <p><b>系统维护通道（非本守卫失效）</b>：以下路径由 {@code ApplicationReadyEvent}
 * 系统启动事件触发，执行有意的全局维护（启动恢复/超时清理），经 JdbcTemplate
 * 直写绕开本守卫（MyBatis 通道）属既定边界，SQL 不带 tenant 谓词是设计语义：
 * {@code config.StartupTaskRecovery}、{@code knowledge.recovery.KnowledgeStartupRecovery}、
 * {@code knowledge.service.HousekeepingService}。若将来引入 PostgreSQL 行级安全（RLS），
 * 这些路径必须走 {@code 'system'} 哨兵（fail-closed 策略下无 tenant 谓词的 SQL 会被拒）。</p>
 */
public class TenantFilterGuard implements InnerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(TenantFilterGuard.class);

    /** 三档处置模式。 */
    public enum Mode { OFF, ALERT, ENFORCE }

    /**
     * 查询时必须出现 {@code tenant_id} 谓词的表 = {@code scripts/tenant-table-classification.json}
     * 里 {@code probeRegistry=true} 的集合（与该清单由 {@code check-tenant-table-classification.py}
     * 双向锁死，只改一边即红）。<b>刻意不等于</b>「所有带 tenant_id 列的表」：V11 扩列的五表
     * （embeddings / knowledge_processing_spans / knowledge_tag_relations / messages /
     * resource_access_grants）在分类里 {@code probeRegistry=false}——范围由父行传递
     * （{@code authoritativeParent}），无谓词 SELECT 穿透本守卫时由 <b>RLS 兜底</b>（真实
     * PostgreSQL 隔离测试已实证：缺上下文/跨租户均不可见），auto 档另有 TenantLine 改写。
     * 已知误报面：按父键传递范围的查询（如 chunks 按 knowledge_id）也会命中告警——
     * alert 档盘面后，属传递范围的表迁出本表、改在调用面注释范围语义。
     */
    public static final Set<String> TENANT_TABLES = Set.of(
            "audit_logs", "chunk_revisions", "chunks", "custom_agents", "customers", "data_sources",
            "embed_channels", "im_channel_sessions", "im_channels", "knowledge_bases",
            "knowledge_tags", "knowledges", "mcp_metadata", "mcp_oauth_clients",
            "mcp_oauth_tokens", "mcp_services", "mcp_tool_approvals", "memory_doc_affinity",
            "memory_extraction_sessions", "memory_item_embeddings", "memory_items",
            "memory_subjects", "memory_tombstones", "memory_topic_stats",
            "message_suggestion_events", "message_suggestion_sets", "models",
            "resource_bindings", "resources", "sessions", "skills", "storage_backends",
            "sync_logs", "task_dead_letters", "task_pending_ops", "temporary_documents",
            "tenant_api_keys", "tenant_invitations", "tenant_members", "user_kb_pins",
            "user_resource_favorites", "users", "vector_stores", "web_search_providers",
            "wiki_folders", "wiki_page_issues", "wiki_page_revisions", "wiki_pages");

    private final Mode mode;

    public TenantFilterGuard(Mode mode) {
        this.mode = mode;
    }

    /**
 * 语句级白名单（逐表定性，73 条语句全部归类；由 TenantFilterGuardWhitelistTest 逐条核对方法存在且 WHERE 无 tenant_id）。
 * 增删条目必须注明族别。族别口径：
 * <ul>
 * <li><b>认证面</b>——按 hash/bot 身份/邮箱定位，请求期不存在租户上下文；</li>
 * <li><b>调度面</b>——后台轮询全表（IM 渠道投递、数据源同步），天然跨租户；</li>
 * <li><b>跨空间身份关系面</b>——成员/邀请/收藏按 user 维度，天生跨空间；</li>
 * <li><b>按 id/父键传递</b>——UUID 取行 + 上层守卫（requireKb / getKnowledgeInTenant /
 * ChunkAccessGuard）校验归属；或按父键（kb_id / knowledge_id / item_id）传递范围；</li>
 * <li><b>内部任务队列</b>——(task_type, scope, scope_id) 三元组即租户边界。</li>
 * </ul>
 */
    public static final Set<String> ALLOWED_STATEMENTS = Set.of(
            // ── 认证面 ──
            "com.ragagent.auth.apikey.mapper.TenantAPIKeyMapper.listByPlaceholderHash",
            "com.ragagent.auth.apikey.mapper.TenantAPIKeyMapper.listPlatform",
            "com.ragagent.auth.apikey.mapper.TenantAPIKeyMapper.selectByHash",
            "com.ragagent.auth.apikey.mapper.TenantAPIKeyMapper.selectFirstPlaceholderHashId",
            "com.ragagent.auth.mapper.UserMapper.selectById",
            "com.ragagent.auth.mapper.UserMapper.selectCount",
            "com.ragagent.auth.mapper.UserMapper.selectList",
            "com.ragagent.channel.mapper.ImChannelMapper.findByBotIdentity",
            // ── 调度面 ──
            "com.ragagent.channel.mapper.ImChannelMapper.listEnabled",
            "com.ragagent.datasource.mapper.DataSourceMapper.selectActive",
            "com.ragagent.datasource.mapper.SyncLogMapper.countByStatus",
            "com.ragagent.datasource.mapper.SyncLogMapper.selectLatest",
            // 过期附件回收：全局扫 expires_at，天然跨租户（同 mapper 的其它 selectList 均带 tenant_id）
            "com.ragagent.session.mapper.TemporaryDocumentMapper.selectList",
            // ── 跨空间身份关系面 ──
            "com.ragagent.auth.mapper.TenantMemberMapper.selectList",
            "com.ragagent.auth.mapper.TenantInvitationMapper.selectCount",
            "com.ragagent.auth.mapper.TenantInvitationMapper.selectList",
            "com.ragagent.knowledge.mapper.UserKbPinMapper.selectList",
            // ── 按 id/父键传递（上层守卫校验归属）──
            // storage 资源按 handle/物理路径/id 定位（能力令牌与引用解析面），归属由调用点校验
            "com.ragagent.storage.mapper.ResourceMapper.getById",
            "com.ragagent.storage.mapper.ResourceMapper.getByHandle",
            "com.ragagent.storage.mapper.ResourceMapper.getByPhysicalPath",
            "com.ragagent.knowledge.mapper.ChunkMapper.selectById",
            "com.ragagent.knowledge.mapper.ChunkMapper.selectCount",
            "com.ragagent.knowledge.mapper.ChunkMapper.selectList",
            "com.ragagent.knowledge.mapper.KnowledgeMapper.selectById",
            "com.ragagent.knowledge.mapper.KnowledgeMapper.selectCount",
            "com.ragagent.knowledge.mapper.KnowledgeMapper.selectList",
            "com.ragagent.knowledge.mapper.KnowledgeBaseMapper.selectById",
            "com.ragagent.knowledge.mapper.KnowledgeBaseMapper.selectList",
            "com.ragagent.knowledge.mapper.KnowledgeTagMapper.maxSeqId",
            "com.ragagent.memory.mapper.MemoryItemEmbeddingMapper.selectByItemId",
            "com.ragagent.session.mapper.SessionMapper.selectList",
            "com.ragagent.datasource.mapper.DataSourceMapper.selectByIdOrNull",
            "com.ragagent.datasource.mapper.DataSourceMapper.selectByKnowledgeBase",
            "com.ragagent.datasource.mapper.SyncLogMapper.selectByDataSource",
            "com.ragagent.datasource.mapper.SyncLogMapper.selectByIdOrNull",
            "com.ragagent.channel.mapper.ImChannelMapper.getById",
            "com.ragagent.channel.mapper.EmbedChannelMapper.getById",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.countByType",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.countByTypeLight",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.countList",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.countLiveById",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.countOrphans",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.countPagesByFolder",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.countPagesInFolder",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.findPagesByNormalizedTitles",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.list",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listAll",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listBySourceRef",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listByType",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listByTypeLight",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listByTypeRecent",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listLiteBySlugs",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listPagesByFolderIds",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listPagesCursor",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listSlugsBySourceRef",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.listSummariesByKnowledgeIDs",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.search",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.selectAllLiveSlugs",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.selectLiveBySlug",
            "com.ragagent.knowledge.wiki.mapper.WikiPageMapper.selectLiveSlugs",
            "com.ragagent.knowledge.wiki.mapper.WikiFolderMapper.countLiveById",
            "com.ragagent.knowledge.wiki.mapper.WikiFolderMapper.listAllFolders",
            "com.ragagent.knowledge.wiki.mapper.WikiFolderMapper.listChildFolders",
            "com.ragagent.knowledge.wiki.mapper.WikiFolderMapper.listDistinctPaths",
            "com.ragagent.knowledge.wiki.mapper.WikiFolderMapper.selectChildByName",
            "com.ragagent.knowledge.wiki.mapper.WikiFolderMapper.selectFolderById",
            "com.ragagent.knowledge.wiki.mapper.WikiPageRevisionMapper.countRevisions",
            "com.ragagent.knowledge.wiki.mapper.WikiPageRevisionMapper.listRevisions",
            "com.ragagent.knowledge.wiki.mapper.WikiPageRevisionMapper.selectRevision",
            "com.ragagent.knowledge.wiki.mapper.WikiPageIssueMapper.listIssues",
            // ── 内部任务队列（scope 三元组即租户边界）──
            "com.ragagent.knowledge.wiki.mapper.TaskPendingOpMapper.distinctIngestScopeIds",
            "com.ragagent.knowledge.wiki.mapper.TaskPendingOpMapper.selectById",
            "com.ragagent.knowledge.wiki.mapper.TaskPendingOpMapper.selectCount",
            "com.ragagent.knowledge.wiki.mapper.TaskPendingOpMapper.selectList",
            "com.ragagent.knowledge.wiki.mapper.TaskDeadLetterMapper.selectList");

    /** raw {@code ResultHandler} 是父接口签名：参数化会因擦除相同而破坏覆盖（name clash），
     *  MyBatis 侧未提供通配签名，故此处只能按 raw 覆写并就地抑制。 */
    @Override
    @SuppressWarnings("rawtypes")
    public void beforeQuery(Executor executor, MappedStatement ms, Object parameter,
                            org.apache.ibatis.session.RowBounds rowBounds,
                            org.apache.ibatis.session.ResultHandler resultHandler,
                            org.apache.ibatis.mapping.BoundSql boundSql) {
        if (mode == Mode.OFF || ms.getSqlCommandType() != SqlCommandType.SELECT) {
            return;
        }
        if (TenantDatabaseScope.isSystem()) {
            return; // 系统通道语义：跨租户查询由调用点负责范围
        }
        String sql = boundSql.getSql();
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(sql);
        } catch (Exception e) {
            return; // fail-open，理由同 FullTableWriteGuard
        }
        // JSqlParser 4.7+：普通 SELECT 的 parse 结果即 PlainSelect 本身
        // （旧的 Select.getSelectBody() 已废弃）；UNION/SetOperation 不满足即不查
        if (!(statement instanceof PlainSelect plain)) {
            return; // UNION/复合查询 v1 不查（边界见类注释）
        }
        if (!(plain.getFromItem() instanceof Table table)) {
            return; // FROM 子查询/函数 v1 不查
        }
        String name = table.getName().toLowerCase();
        if (!TENANT_TABLES.contains(name)) {
            return;
        }
        if (ALLOWED_STATEMENTS.contains(ms.getId())) {
            return;
        }
        String where = plain.getWhere() == null ? "" : plain.getWhere().toString().toLowerCase();
        if (where.contains("tenant_id")) {
            return; // 子查询里出现也算过（宁漏勿误，边界见类注释）
        }
        switch (mode) {
            case ENFORCE -> throw new MybatisPlusException(
                    "SELECT " + name + " 未带 tenant_id 谓词：" + ms.getId()
                            + "（传递范围则把表迁出 TenantFilterGuard.TENANT_TABLES 并注释范围语义；漏过滤则补条件）");
            default -> log.warn("[TenantFilterGuard] SELECT {} 未带 tenant_id 谓词：{}"
                            + "（alert 档只盘面不拦截；传递范围/白名单/补条件三选一，见类注释）",
                    name, ms.getId());
        }
    }
}
