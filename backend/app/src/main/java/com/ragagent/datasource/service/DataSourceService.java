package com.ragagent.datasource.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditOutcome;
import com.ragagent.datasource.api.DataSourceCode;
import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.DataSourceConfig;
import com.ragagent.datasource.domain.DataSourceConstants;
import com.ragagent.datasource.domain.DataSourceSchedulePort;
import com.ragagent.datasource.domain.Resource;
import com.ragagent.datasource.domain.connector.Connector;
import com.ragagent.datasource.domain.connector.ConnectorRegistry;
import com.ragagent.datasource.domain.support.DataSourceException;
import com.ragagent.datasource.domain.support.DataSourceIds;
import com.ragagent.datasource.domain.sync.DataSourceSyncHandler;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.domain.sync.DataSourceSyncTaskQueue;
import com.ragagent.datasource.domain.sync.SyncLog;
import com.ragagent.datasource.repository.DataSourceRepository;
import com.ragagent.datasource.repository.SyncLogRepository;
import com.ragagent.datasource.service.sync.DataSourceSyncAuditWriter;
import com.ragagent.datasource.service.sync.DataSourceSyncErrors;
import com.ragagent.datasource.service.sync.DataSourceSyncInitiatorResolver;
import com.ragagent.datasource.service.sync.KnowledgeBridge;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantConfigLookup;
import com.ragagent.framework.tracing.TraceInjector;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 数据源的应用服务。
 *
 * <h2>职责边界</h2>
 * <ol>
 *   <li><b>管理面</b>：17 条 HTTP 路由的全部业务语义（CRUD、凭据子资源、连接校验、
 *       资源枚举、同步控制、同步日志）；</li>
 *   <li><b>数据面</b>：{@link DataSourceSyncHandler}——把队列里的
 *       {@code datasource:sync} 任务真正跑起来（抓取 → 灌入 → 检查点 → 落结果）。</li>
 * </ol>
 *
 * <h2>上下文与取消</h2>
 * <p>租户/主体走 {@code TenantContext}（ThreadLocal），取消走<b>线程中断</b>
 * （{@code DataSourceSyncTaskHandler#handle} 跑在队列的虚拟线程上，超时由 {@code Future.cancel(true)} 打断）。
 * 因此跨层调用一律显式传参——尤其
 * {@link KnowledgeBridge}：它把租户当参数，因为同步线程上没有请求上下文。</p>
 *
 * <h2>公开端点与方法的对应</h2>
 * <table>
 *   <tr><td>新建 / 查 / 列表 / 更新 / 删</td><td>{@link #createDataSource} / {@link #getDataSource} /
 *       {@link #listDataSources} / {@link #updateDataSource} / {@link #deleteDataSource}</td></tr>
 *   <tr><td>凭据子资源</td><td>{@link #updateDataSourceCredentials} / {@link #clearDataSourceCredentials}</td></tr>
 *   <tr><td>连接校验 / 试连</td><td>{@link #validateConnection} / {@link #validateCredentials}</td></tr>
 *   <tr><td>资源枚举 / 祖先解析</td><td>{@link #listAvailableResources} / {@link #resolveResourceAncestors}</td></tr>
 *   <tr><td>同步控制 / 日志</td><td>{@link #manualSync} / {@link #pauseDataSource} / {@link #resumeDataSource} /
 *       {@link #getSyncLogs} / {@link #getSyncLog}</td></tr>
 *   <tr><td>队列任务的执行入口</td><td>{@code DataSourceSyncTaskHandler#handle}</td></tr>
 * </table>
 *
 * <h2>错误语义：哨兵 message → 异常类型</h2>
 * <ul>
 *   <li>{@value #ERR_DATA_SOURCE_INVALID} → {@link com.ragagent.datasource.domain.support.DataSourceException}
 *       （handler 直接把 message 当响应体输出）；</li>
 *   <li>{@value #ERR_KNOWLEDGE_BASE_NOT_FOUND} 与
 *       {@value #ERR_DATA_SOURCE_NOT_ACTIVE} → {@link com.ragagent.datasource.domain.support.DataSourceException}；</li>
 *   <li>{@link com.ragagent.datasource.domain.connector.ConnectorException.InvalidConfig}（{@value #ERR_INVALID_CONFIG}）；</li>
 *   <li>注册表未命中 → {@link com.ragagent.datasource.domain.connector.ConnectorException.NotFound}
 *       （{@code "connector type not found in registry"}）。</li>
 * </ul>
 * <p>仓储的 {@code findById} 未命中抛 {@link DataSourceException.NotFoundException}
 * ——service 原样上抛，由 handler 映射成 404。</p>
 *
 * <h2>实现边界（逐条都有理由，见各方法注释）</h2>
 * <ol>
 *   <li><b>进程内队列</b>：拿不到重试计数，
 *       所以 {@code streamStartCursor} 的 attempt 恒为 0（首次尝试）；
 *       拿不到任务 ID，所以同步审计的 details 少
 *       {@code task_id} 一个键（{@code trigger} 与 {@code processing_status} 照常）。</li>
 *   <li><b>langfuse 追踪注入是 no-op</b>。</li>
 *   <li><b>知识库写入是"最小闭环"</b>，见 {@link KnowledgeBridge} 的类注释。</li>
 * </ol>
 */
@Service
public class DataSourceService {

    private static final Logger log = LoggerFactory.getLogger(DataSourceService.class);

    static final ObjectMapper MAPPER = JsonMappers.lenient();

    /** 配置不合法的哨兵 message。 */
    public static final String ERR_DATA_SOURCE_INVALID = "data source configuration is invalid";
    /** 知识库不存在的哨兵 message。 */
    public static final String ERR_KNOWLEDGE_BASE_NOT_FOUND = "knowledge base not found";
    /** 数据源未激活的哨兵 message。 */
    public static final String ERR_DATA_SOURCE_NOT_ACTIVE = "data source is not active";
    /** 配置不合法（连接器侧）的哨兵 message。 */
    public static final String ERR_INVALID_CONFIG = "invalid configuration";
    final DataSourceRepository dsRepo;
    final SyncLogRepository syncLogRepo;
    final KnowledgeBridge knowledge;
    final DataSourceSyncTaskQueue taskQueue;
    final ConnectorRegistry connectorRegistry;
    final DataSourceSchedulePort scheduler;
    final TenantConfigLookup tenantService;

    /** 结果落库协作者（构造期装配）。 */

    /** 审计与尽力而为落库协作者（构造期装配）。 */
    final DataSourceSyncAuditWriter auditWriter;

    /** 条目灌入协作者（构造期装配）。 */

    /** 配置解析与校验（构造期装配）。 */
    final DataSourceConfigCodec configCodec;

    public DataSourceService(DataSourceRepository dsRepo,
                             SyncLogRepository syncLogRepo,
                             KnowledgeBridge knowledge,
                             DataSourceSyncTaskQueue taskQueue,
                             ConnectorRegistry connectorRegistry,
                             DataSourceSchedulePort scheduler,
                             TenantConfigLookup tenantService,
                             DataSourceSyncAuditWriter auditWriter) {
        this.dsRepo = dsRepo;
        this.syncLogRepo = syncLogRepo;
        this.knowledge = knowledge;
        this.taskQueue = taskQueue;
        this.connectorRegistry = connectorRegistry;
        this.scheduler = scheduler;
        this.tenantService = tenantService;
        this.auditWriter = auditWriter;
        this.configCodec = new DataSourceConfigCodec(connectorRegistry);
    }

    /**
     * 知识库归属校验：
     * 找不到 → {@code knowledge base not found}；租户不符 → <b>同一个</b>错误
     * （不泄漏"这个 id 确实存在，只是不属于你"）。
     */
    KnowledgeBaseRowView requireOwnedKnowledgeBase(String kbId, Long tenantId) {
        KnowledgeBaseRowView kb = knowledge.findKnowledgeBase(kbId);
        if (kb == null) {
            throw new DataSourceException(ERR_KNOWLEDGE_BASE_NOT_FOUND, DataSourceCode.KB_NOT_FOUND);
        }
        if (!Objects.equals(kb.getTenantId(), tenantId)) {
            throw new DataSourceException(ERR_KNOWLEDGE_BASE_NOT_FOUND, DataSourceCode.KB_NOT_FOUND);
        }
        return kb;
    }


    // ── 管理面 ──

    /**
     * 新建数据源。
     *
     * <p>顺序有语义：<b>先</b>查知识库（不存在 → {@code knowledge base not found}）、
     * <b>再</b>检查连接器类型（未登记 → {@code connector type not found in registry}）、
     * <b>再</b>剥非密钥凭据并落 {@code ds.Config}、<b>最后</b>跑一次真实连接校验。
     * 前两步的判定对象不同（一个是另一个租户的库、一个是没实现的连接器），
     * 换顺序会让错误文案变。</p>
     */
    public DataSource createDataSource(DataSource ds) {
        if (ds == null) {
            throw new DataSourceException(ERR_DATA_SOURCE_INVALID, DataSourceCode.CONFIGURATION_INVALID);
        }
        requireOwnedKnowledgeBase(IdCodec.format(ds.getKnowledgeBaseId()), ds.getTenantId());
        connectorRegistry.get(ds.getType());

        DataSourceConfig cfg = ds.parseConfig();
        if (cfg != null) {
            cfg.stripNonSecretCredentials(ds.getType());
            ds.setConfig(cfg.toJSON());
        }
        configCodec.validateDataSourceConfig(ds);

        dsRepo.create(ds);

        if (ds.getSyncSchedule() != null && !ds.getSyncSchedule().isEmpty()
                && DataSourceConstants.DATA_SOURCE_STATUS_ACTIVE.equals(ds.getStatus())) {
            try {
                scheduler.addOrUpdate(ds);
            } catch (RuntimeException e) {
                log.warn("[datasource] failed to register cron for ds={}", ds.getId(), e);
            }
        }

        log.info("[datasource] data source created: id={} type={} kb={}",
                ds.getId(), ds.getType(), ds.getKnowledgeBaseId());
        auditWriter.recordKbActivity(ds.getTenantId(), IdCodec.format(ds.getKnowledgeBaseId()),
                AuditAction.DATASOURCE_CREATED, "data_source", IdCodec.format(ds.getId()),
                AuditOutcome.SUCCESS, DataSourceSyncAuditWriter.mapOf("name", ds.getName(), "type", ds.getType()),
                null, false);
        return ds;
    }

    /** 查询单个数据源：仓储未命中抛 NotFound，原样上抛。 */
    public DataSource getDataSource(String id) {
        Long numericId = DataSourceIds.optionalId(id);
        if (numericId == null) {
            throw new DataSourceException.NotFoundException("data source not found",
                    DataSourceCode.DATA_SOURCE_NOT_FOUND);
        }
        return dsRepo.findById(numericId);
    }

    /**
     * 列出某知识库下的数据源，给每个补上"最近一次同步日志"。
     *
     * <p>{@code findLatest} 失败被忽略；它查不到时回
     * {@code null} 而不是错误，所以 {@code latest_sync_log} 的缺省形态是不输出该键。
     * 注意这一路<b>不</b>回填 {@code total_items_synced}（那个字段恒为 0）。</p>
     */
    public List<DataSource> listDataSources(String kbId) {
        List<DataSource> dataSources;
        try {
            dataSources = dsRepo.findByKnowledgeBase(DataSourceIds.optionalId(kbId));
        } catch (RuntimeException e) {
            log.error("[datasource] failed to list data sources", e);
            throw e;
        }
        for (DataSource ds : dataSources) {
            SyncLog latest = null;
            try {
                latest = syncLogRepo.findLatest(ds.getId());
            } catch (RuntimeException ignored) {
                // "最近一次日志查不到"不算错误
            }
            if (latest != null) {
                ds.setLatestSyncLog(latest);
            }
        }
        return dataSources;
    }

    /**
     * 更新数据源。
     *
     * <h2>凭据永不从这条端点流入</h2>
     * <p>凭据住在 {@code /credentials} 子资源后面，PUT 主体里
     * 就算带了也要被<b>整块换回库里的旧值</b>。Config 的其余部分
     * （Type / ResourceIDs / Settings）照常流过去。带了凭据只记一条 warn——
     * 那是"还有老客户端在用"的信号，不是错误。</p>
     *
     * <h2>什么时候才跑连接校验</h2>
     * <p>只有"库里有可用凭据"<b>且</b>（类型变了<b>或</b>解析后的配置真的变了）才校验。
     * 理由：还没存过凭据时校验必然失败（没 token 可调），
     * 而结构完全相同的重复提交没必要再打一次外部 API。</p>
     *
     * <p>⚠️ {@code configActuallyChanged} 判"整块配置是否
     * 逐字段相同"：用<b>规范化 JSON 树相等</b>表达（字段集为
     * type / credentials / resourceIds / settings），见 {@code configDeepEquals}。</p>
     */
    public DataSource updateDataSource(DataSource ds) {
        if (ds == null || ds.getId() == null) {
            throw new DataSourceException(ERR_DATA_SOURCE_INVALID, DataSourceCode.CONFIGURATION_INVALID);
        }
        DataSource existing = dsRepo.findById(ds.getId());

        if (ds.getKnowledgeBaseId() == null) {
            ds.setKnowledgeBaseId(existing.getKnowledgeBaseId());
        }
        if (!Objects.equals(ds.getKnowledgeBaseId(), existing.getKnowledgeBaseId())) {
            throw new DataSourceException(DataSourceSyncErrors.ERR_KB_CHANGE_FORBIDDEN, DataSourceCode.KB_CHANGE_FORBIDDEN);
        }

        if (ds.getTenantId() == null || ds.getTenantId() == 0L) {
            ds.setTenantId(existing.getTenantId());
        }
        if (!Objects.equals(ds.getTenantId(), existing.getTenantId())) {
            throw new DataSourceException(ERR_DATA_SOURCE_INVALID, DataSourceCode.CONFIGURATION_INVALID);
        }

        DataSourceConfig mergedCfg = null;
        DataSourceConfig existingParsedCfg = null;
        if (ds.getConfig() != null) {
            DataSourceConfig incomingCfg = ds.parseConfig();
            DataSourceConfig existingCfg = existing.parseConfig();
            if (incomingCfg != null) {
                if (incomingCfg.hasCredentials()) {
                    log.warn("[datasource] deprecated: credentials in PUT /datasource/{} body are "
                            + "ignored; use PUT /credentials instead", ds.getId());
                }
                DataSourceConfig merged = new DataSourceConfig();
                merged.setType(incomingCfg.getType());
                merged.setResourceIds(incomingCfg.getResourceIds());
                merged.setSettings(incomingCfg.getSettings());
                merged.setCredentials(existingCfg == null ? null : existingCfg.getCredentials());
                merged.stripNonSecretCredentials(ds.getType());
                ds.setConfig(merged.toJSON());
                mergedCfg = merged;
                existingParsedCfg = existingCfg;
            }
        }

        boolean configActuallyChanged = true;
        if (mergedCfg != null && existingParsedCfg != null) {
            configActuallyChanged = !DataSourceConfigCodec.configDeepEquals(mergedCfg, existingParsedCfg);
        }
        boolean hasCreds = mergedCfg != null
                && mergedCfg.hasConfiguredCredentials(ds.getType());
        if (hasCreds && (!Objects.equals(ds.getType(), existing.getType()) || configActuallyChanged)) {
            configCodec.validateDataSourceConfig(ds);
        }

        try {
            dsRepo.update(ds);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to update data source", e);
            throw e;
        }

        try {
            scheduler.addOrUpdate(ds);
        } catch (RuntimeException e) {
            log.warn("[datasource] failed to update cron for ds={}", ds.getId(), e);
        }

        log.info("[datasource] data source updated: id={}", ds.getId());
        auditWriter.recordKbActivity(ds.getTenantId(), IdCodec.format(ds.getKnowledgeBaseId()),
                AuditAction.DATASOURCE_UPDATED, "data_source", IdCodec.format(ds.getId()),
                AuditOutcome.SUCCESS,
                DataSourceSyncAuditWriter.mapOf("name", ds.getName(), "type", ds.getType(),
                        "changed_fields", List.of("settings")),
                null, false);
        return ds;
    }

    /**
     * 整张 map 原子替换凭据。
     *
     * <p>不能按 key 打补丁——"配了一半的凭据"根本认证不了，所以旧的一律丢弃。
     * 写库<b>之后</b>立刻跑一次真实连接校验，让用户当场知道新 token 对不对，
     * 而不是等下一次定时同步才发现。</p>
     */
    public DataSource updateDataSourceCredentials(String id, Map<String, Object> credentials) {
        if (id == null || id.isEmpty()) {
            throw new DataSourceException(ERR_DATA_SOURCE_INVALID, DataSourceCode.CONFIGURATION_INVALID);
        }
        Long numericId = DataSourceIds.optionalId(id);
        if (numericId == null) {
            throw new DataSourceException.NotFoundException("data source not found",
                    DataSourceCode.DATA_SOURCE_NOT_FOUND);
        }
        DataSource existing = dsRepo.findById(numericId);
        DataSourceConfig parsed = existing.parseConfig();
        if (parsed == null) {
            parsed = new DataSourceConfig();
            parsed.setType(existing.getType());
        }
        parsed.setCredentials(credentials);
        parsed.stripNonSecretCredentials(existing.getType());
        existing.setConfig(parsed.toJSON());

        configCodec.validateDataSourceConfig(existing);
        dsRepo.update(existing);
        log.info("[datasource] DataSource credentials updated: id={}", id);
        auditWriter.recordKbActivity(existing.getTenantId(), IdCodec.format(existing.getKnowledgeBaseId()),
                AuditAction.DATASOURCE_UPDATED, "data_source", IdCodec.format(existing.getId()),
                AuditOutcome.SUCCESS,
                DataSourceSyncAuditWriter.mapOf("name", existing.getName(), "type", existing.getType(),
                        "changed_fields", List.of("credentials")),
                null, false);
        return existing;
    }

    /**
     * 清空凭据、幂等。
     *
     * <p>已经是空的时候走的是另一条分支：只把"剥掉非密钥项之后"的配置写回去，
     * <b>不</b>记审计——因为这次调用什么都没改。</p>
     */
    public void clearDataSourceCredentials(String id) {
        if (id == null || id.isEmpty()) {
            throw new DataSourceException(ERR_DATA_SOURCE_INVALID, DataSourceCode.CONFIGURATION_INVALID);
        }
        Long numericId = DataSourceIds.optionalId(id);
        if (numericId == null) {
            throw new DataSourceException.NotFoundException("data source not found",
                    DataSourceCode.DATA_SOURCE_NOT_FOUND);
        }
        DataSource existing = dsRepo.findById(numericId);
        DataSourceConfig parsed = existing.parseConfig();
        if (parsed == null) {
            return;
        }
        parsed.stripNonSecretCredentials(existing.getType());
        if (!parsed.hasConfiguredCredentials(existing.getType())) {
            existing.setConfig(parsed.toJSON());
            dsRepo.update(existing);
            return;
        }
        parsed.setCredentials(null);
        existing.setConfig(parsed.toJSON());
        dsRepo.update(existing);
        log.info("[datasource] DataSource credentials cleared by user: id={}", id);
        auditWriter.recordKbActivity(existing.getTenantId(), IdCodec.format(existing.getKnowledgeBaseId()),
                AuditAction.DATASOURCE_UPDATED, "data_source", IdCodec.format(existing.getId()),
                AuditOutcome.SUCCESS,
                DataSourceSyncAuditWriter.mapOf("name", existing.getName(), "type", existing.getType(),
                        "changed_fields", List.of("credentials")),
                null, false);
    }

    /**
     * 删除数据源：软删 + 摘定时任务 + 作废在途同步日志。
     *
     * <p>第三步让"已经排队但还没跑的同步任务"不再重试——它们醒来时会发现数据源
     * 已删（{@code DataSourceSyncTaskHandler#handle} 的第一段），把同步日志置成 canceled 后安静返回。</p>
     */
    public void deleteDataSource(String id) {
        Long numericId = DataSourceIds.optionalId(id);
        if (numericId == null) {
            throw new DataSourceException.NotFoundException("data source not found",
                    DataSourceCode.DATA_SOURCE_NOT_FOUND);
        }
        DataSource existing = dsRepo.findById(numericId);

        try {
            dsRepo.delete(numericId);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to delete data source", e);
            throw e;
        }

        scheduler.remove(IdCodec.format(existing.getId()));

        try {
            syncLogRepo.cancelPendingByDataSource(numericId);
        } catch (RuntimeException e) {
            log.warn("[datasource] failed to cancel pending sync logs for ds={}", id, e);
        }

        log.info("[datasource] data source deleted: id={}", id);
        auditWriter.recordKbActivity(existing.getTenantId(), IdCodec.format(existing.getKnowledgeBaseId()),
                AuditAction.DATASOURCE_DELETED, "data_source", IdCodec.format(existing.getId()),
                AuditOutcome.SUCCESS,
                DataSourceSyncAuditWriter.mapOf("name", existing.getName(), "type", existing.getType()),
                null, false);
    }

    /**
     * 校验已存连接。
     *
     * <p>校验失败<b>不是</b>只回个错误就完事：它把数据源置为 {@code error} 并落库，
     * 好让列表页立刻显示"这个源连不上"。反向也对称——原本是 error 的源校验通过后
     * 会回到 active 并清掉错误消息（这个清空必须走 {@code update}，
     * 因为普通更新跳过零值）。</p>
     */
    public void validateConnection(String dsId) {
        DataSource ds = getDataSource(dsId);
        Connector connector = connectorRegistry.get(ds.getType());
        DataSourceConfig config = DataSourceConfigCodec.parseConfigOrInvalid(ds);
        try {
            connector.validate(config);
        } catch (RuntimeException e) {
            ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_ERROR);
            ds.setErrorMessage(e.getMessage());
            auditWriter.bestEffortUpdate(ds);
            throw e;
        }
        if (DataSourceConstants.DATA_SOURCE_STATUS_ERROR.equals(ds.getStatus())) {
            ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_ACTIVE);
            ds.setErrorMessage("");
            auditWriter.bestEffortUpdate(ds);
        }
    }

    /**
     * 用裸凭据试连，<b>什么都不落库</b>
     * ——前端"测试连接"按钮走的就是这条，用户还没保存就该能试。
     */
    public void validateCredentials(String connectorType, Map<String, Object> credentials) {
        Connector connector = connectorRegistry.get(connectorType);
        DataSourceConfig config = new DataSourceConfig();
        config.setType(connectorType);
        config.setCredentials(credentials);
        connector.validate(config);
    }

    /** 列出某数据源的可同步资源。 */
    public List<Resource> listAvailableResources(String dsId, String parentId) {
        DataSource ds = getDataSource(dsId);
        Connector connector = connectorRegistry.get(ds.getType());
        DataSourceConfig config = DataSourceConfigCodec.parseConfigOrInvalid(ds);
        List<Resource> resources;
        try {
            resources = connector.listResources(config, parentId);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to list resources", e);
            throw e;
        }
        return resources;
    }

    /**
     * 解析资源祖先。
     *
     * <p>⚠️ <b>空入参直接短路</b>：{@code resourceIds} 为空时直接回空列表，
     * 连数据源都不查——所以"给一个不存在的数据源 + 空 resourceIds"回的是
     * <b>200 + {"ancestors":[]}</b>，不是 404。这条实测行为很容易在重构时被"顺手修正"。</p>
     */
    public List<String> resolveResourceAncestors(String dsId, List<String> resourceIds) {
        if (resourceIds == null || resourceIds.isEmpty()) {
            return new ArrayList<>();
        }
        DataSource ds = getDataSource(dsId);
        Connector connector = connectorRegistry.get(ds.getType());
        DataSourceConfig config = DataSourceConfigCodec.parseConfigOrInvalid(ds);
        List<String> ancestors;
        try {
            ancestors = connector.resolveResourceAncestors(config, resourceIds);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to resolve resource ancestors", e);
            throw e;
        }
        return ancestors;
    }

    // ── 同步控制 ──

    /**
     * 手动触发同步。
     *
     * <p>三态才允许手动同步：active / error / paused（paused 也允许——"暂停"停的是
     * 定时排期，不是手动触发）。</p>
     *
     * <p><b>投递失败会把两侧都写成失败</b>：sync_log 落 failed + 完成时间 + 错误原文，
     * data_source 落 error + {@code "Failed to enqueue sync: <原因>"}（paused 的源不改
     * 状态——它本来就是因为在暂停才没排期）。</p>
     *
     * <h2>TaskID</h2>
     * <p>这里显式生成 UUID 当 TaskID（语义：不与任何东西去重）。
     * 审计里的 {@code task_id} 是不透明串，前端只回显。</p>
     */
    public SyncLog manualSync(String dsId) {
        DataSource ds = getDataSource(dsId);

        String status = ds.getStatus();
        if (!DataSourceConstants.DATA_SOURCE_STATUS_ACTIVE.equals(status)
                && !DataSourceConstants.DATA_SOURCE_STATUS_ERROR.equals(status)
                && !DataSourceConstants.DATA_SOURCE_STATUS_PAUSED.equals(status)) {
            throw new DataSourceException(ERR_DATA_SOURCE_NOT_ACTIVE, DataSourceCode.NOT_ACTIVE);
        }

        SyncLog syncLog = new SyncLog();
        syncLog.setDataSourceId(ds.getId());
        syncLog.setTenantId(ds.getTenantId());
        syncLog.setStatus(DataSourceConstants.SYNC_LOG_STATUS_RUNNING);
        syncLog.setStartedAt(OffsetDateTime.now(ZoneOffset.UTC));
        try {
            syncLogRepo.create(syncLog);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to create sync log", e);
            throw e;
        }

        String taskId = UUID.randomUUID().toString();
        // 入队侧注入追踪上下文：把请求的
        // traceparent 打进载荷（嵌套 tracing 键），worker 侧续接同一棵树
        DataSourceSyncPayload payload = DataSourceSyncPayload.withTracing(
                DataSourceSyncInitiatorResolver.taskInitiatorFromContext(), "manual",
                IdCodec.format(ds.getId()), ds.getTenantId(),
                IdCodec.format(syncLog.getId()), false, 0,
                TraceInjector.inject());

        try {
            // Outcome 在此路径未分支处理（重复任务 TASK_ID_CONFLICT 亦按已受理继续）——
            // 如需区分请先对齐 DataSourceSyncTaskQueue.Outcome 的文档语义
            taskQueue.enqueue(payload, taskId, DataSourceSchedulePort.MAX_RETRY, DataSourceSchedulePort.TASK_TIMEOUT);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to enqueue sync task", e);
            syncLog.setStatus(DataSourceConstants.SYNC_LOG_STATUS_FAILED);
            syncLog.setFinishedAt(OffsetDateTime.now(ZoneOffset.UTC));
            syncLog.setErrorMessage(e.getMessage());
            auditWriter.bestEffortUpdateLog(syncLog);
            if (!DataSourceConstants.DATA_SOURCE_STATUS_PAUSED.equals(ds.getStatus())) {
                ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_ERROR);
            }
            ds.setErrorMessage("Failed to enqueue sync: " + e.getMessage());
            auditWriter.bestEffortUpdate(ds);
            auditWriter.recordKbActivity(ds.getTenantId(), IdCodec.format(ds.getKnowledgeBaseId()),
                    AuditAction.DATASOURCE_SYNC_FAILED, "data_source", IdCodec.format(ds.getId()),
                    AuditOutcome.FAILED,
                    DataSourceSyncAuditWriter.mapOf("name", ds.getName(), "type", ds.getType(),
                            "syncLogId", IdCodec.format(syncLog.getId()), "trigger", "manual"),
                    null, false);
            throw e;
        }

        log.info("[datasource] sync task enqueued: ds={} syncLog={}", dsId, syncLog.getId());
        auditWriter.recordKbActivity(ds.getTenantId(), IdCodec.format(ds.getKnowledgeBaseId()),
                AuditAction.DATASOURCE_SYNC_STARTED, "data_source", IdCodec.format(ds.getId()),
                AuditOutcome.ACCEPTED,
                DataSourceSyncAuditWriter.mapOf("name", ds.getName(), "type", ds.getType(),
                        "syncLogId", IdCodec.format(syncLog.getId()), "taskId", taskId,
                        "trigger", "manual", "processing_status", "pending"),
                null, false);
        return syncLog;
    }

    /** 暂停数据源：置 paused + 摘掉 cron 排期。 */
    public void pauseDataSource(String id) {
        DataSource ds = getDataSource(id);
        ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_PAUSED);
        try {
            dsRepo.update(ds);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to pause data source", e);
            throw e;
        }
        scheduler.remove(IdCodec.format(ds.getId()));
        log.info("[datasource] data source paused: id={}", id);
        auditWriter.recordKbActivity(ds.getTenantId(), IdCodec.format(ds.getKnowledgeBaseId()),
                AuditAction.DATASOURCE_PAUSED, "data_source", IdCodec.format(ds.getId()),
                AuditOutcome.SUCCESS,
                DataSourceSyncAuditWriter.mapOf("name", ds.getName(), "type", ds.getType()), null, false);
    }

    /** 恢复数据源：置 active 并重新注册 cron。 */
    public void resumeDataSource(String id) {
        DataSource ds = getDataSource(id);
        ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_ACTIVE);
        try {
            dsRepo.update(ds);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to resume data source", e);
            throw e;
        }
        try {
            scheduler.addOrUpdate(ds);
        } catch (RuntimeException e) {
            log.warn("[datasource] failed to re-register cron for ds={}", ds.getId(), e);
        }
        log.info("[datasource] data source resumed: id={}", id);
        auditWriter.recordKbActivity(ds.getTenantId(), IdCodec.format(ds.getKnowledgeBaseId()),
                AuditAction.DATASOURCE_RESUMED, "data_source", IdCodec.format(ds.getId()),
                AuditOutcome.SUCCESS,
                DataSourceSyncAuditWriter.mapOf("name", ds.getName(), "type", ds.getType()), null, false);
    }

    /** 查询某数据源的同步日志列表。 */
    public List<SyncLog> getSyncLogs(String dsId, int limit, int offset) {
        try {
            return syncLogRepo.findByDataSource(DataSourceIds.optionalId(dsId), limit, offset);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to get sync logs", e);
            throw e;
        }
    }

    /** 查询单条同步日志：未命中抛 NotFound（handler 映射成 404）。 */
    public SyncLog getSyncLog(String syncLogId) {
        Long numericId = DataSourceIds.optionalId(syncLogId);
        if (numericId == null) {
            throw new DataSourceException.NotFoundException("sync log not found",
                    DataSourceCode.SYNC_LOG_NOT_FOUND);
        }
        return syncLogRepo.findById(numericId);
    }

}
