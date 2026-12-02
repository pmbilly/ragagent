package com.ragagent.datasource.service.sync;

import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.DataSourceConfig;
import com.ragagent.datasource.domain.DataSourceConstants;
import com.ragagent.datasource.domain.connector.Connector;
import com.ragagent.datasource.domain.connector.ConnectorRegistry;
import com.ragagent.datasource.domain.support.DataSourceException;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.domain.sync.SyncLog;
import com.ragagent.datasource.repository.DataSourceRepository;
import com.ragagent.datasource.repository.SyncLogRepository;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import java.lang.reflect.Method;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 同步任务上下文的加载：数据源、同步日志、知识库、连接器与配置。
 *
 * <p>取消路径（数据源/知识库已删）在这里把日志标成 canceled 后返回 {@code null}；
 * 确定性失败（KB 归属不符、连接器缺失）按原语义上抛。执行路径由调用方选择。</p>
 */
@Component
public final class DataSourceSyncContextLoader {

    private static final Logger log = LoggerFactory.getLogger(DataSourceSyncContextLoader.class);

    private final DataSourceRepository dsRepo;
    private final SyncLogRepository syncLogRepo;
    private final KnowledgeBridge knowledge;
    private final ConnectorRegistry connectorRegistry;
    private final DataSourceSyncAuditWriter auditWriter;

    public DataSourceSyncContextLoader(DataSourceRepository dsRepo, SyncLogRepository syncLogRepo,
            KnowledgeBridge knowledge, ConnectorRegistry connectorRegistry,
            DataSourceSyncAuditWriter auditWriter) {
        this.dsRepo = dsRepo;
        this.syncLogRepo = syncLogRepo;
        this.knowledge = knowledge;
        this.connectorRegistry = connectorRegistry;
        this.auditWriter = auditWriter;
    }

    /** 已加载的任务上下文；{@code null} 表示已按原语义取消（日志已更新）。 */
    public record SyncTaskContext(DataSource ds, SyncLog syncLog, DataSourceConfig config,
            Connector connector, boolean wasPaused) {}

    public SyncTaskContext load(DataSourceSyncPayload payload) {
        DataSource ds = loadDataSource(payload);
        if (ds == null) {
            return null;
        }
        SyncLog syncLog = loadSyncLog(payload);
        if (syncLog == null) {
            return null;
        }
        KnowledgeBaseRowView kb = requireKnowledgeBase(ds, syncLog, payload);
        if (kb == null) {
            return null;
        }
        boolean wasPaused = DataSourceConstants.DATA_SOURCE_STATUS_PAUSED.equals(ds.getStatus());
        Connector connector = requireConnector(ds, syncLog, wasPaused);
        DataSourceConfig config = parseConfig(ds, syncLog, wasPaused);
        if (config == null) {
            return null;
        }
        // 把 KB 的多模态/VLM 开关透给连接器——它据此决定要不要抽内嵌图片做 OCR。
        // **从不落库**（DataSourceConfig 上该字段是 @JsonIgnore）。
        config.setMultimodalEnabled(isMultimodalEnabled(kb));
        return new SyncTaskContext(ds, syncLog, config, connector, wasPaused);
    }

    private DataSource loadDataSource(DataSourceSyncPayload payload) {
        try {
            return dsRepo.findById(optionalId(payload.dataSourceId()));
        } catch (RuntimeException e) {
            log.debug("[datasource] data source not found (likely deleted), cancelling sync: ds={}",
                    payload.dataSourceId(), e);
            SyncLog syncLog = null;
            try {
                syncLog = syncLogRepo.findById(optionalId(payload.syncLogId()));
            } catch (RuntimeException ignored) {
                // 日志查不到就不改状态，安静返回
            }
            if (syncLog != null) {
                syncLog.setStatus(DataSourceConstants.SYNC_LOG_STATUS_CANCELED);
                syncLog.setFinishedAt(OffsetDateTime.now(ZoneOffset.UTC));
                syncLog.setErrorMessage("data source has been deleted");
                auditWriter.bestEffortUpdateLog(syncLog);
            }
            return null;
        }
    }

    private SyncLog loadSyncLog(DataSourceSyncPayload payload) {
        try {
            return syncLogRepo.findById(optionalId(payload.syncLogId()));
        } catch (RuntimeException e) {
            log.error("[datasource] failed to get sync log", e);
            return null;
        }
    }

    private KnowledgeBaseRowView requireKnowledgeBase(DataSource ds, SyncLog syncLog,
            DataSourceSyncPayload payload) {
        KnowledgeBaseRowView kb = knowledge.findKnowledgeBase(IdCodec.format(ds.getKnowledgeBaseId()));
        if (kb == null) {
            log.debug("[datasource] knowledge base not found (likely deleted), cancelling sync: "
                    + "kb={} ds={}", IdCodec.format(ds.getKnowledgeBaseId()), payload.dataSourceId());
            syncLog.setStatus(DataSourceConstants.SYNC_LOG_STATUS_CANCELED);
            syncLog.setFinishedAt(OffsetDateTime.now(ZoneOffset.UTC));
            syncLog.setErrorMessage("knowledge base has been deleted");
            auditWriter.bestEffortUpdateLog(syncLog);
            return null;
        }
        if (!Objects.equals(kb.getTenantId(), ds.getTenantId())) {
            // KB 归属不符是确定性失败：上抛让队列不再重试
            throw new DataSourceException(DataSourceSyncErrors.ERR_KB_CHANGE_FORBIDDEN
                    + ": data source KB does not belong to its tenant");
        }
        return kb;
    }

    private Connector requireConnector(DataSource ds, SyncLog syncLog, boolean wasPaused) {
        try {
            return connectorRegistry.get(ds.getType());
        } catch (RuntimeException e) {
            log.error("[datasource] connector not found: type={}", ds.getType());
            syncLog.setStatus(DataSourceConstants.SYNC_LOG_STATUS_FAILED);
            syncLog.setFinishedAt(OffsetDateTime.now(ZoneOffset.UTC));
            syncLog.setErrorMessage("Connector not found: " + ds.getType());
            auditWriter.bestEffortUpdateLog(syncLog);
            if (!wasPaused) {
                ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_ERROR);
            }
            ds.setErrorMessage(syncLog.getErrorMessage());
            auditWriter.bestEffortUpdate(ds);
            throw e;
        }
    }

    private DataSourceConfig parseConfig(DataSource ds, SyncLog syncLog, boolean wasPaused) {
        DataSourceConfig config;
        try {
            config = ds.parseConfig();
        } catch (RuntimeException e) {
            config = null;
        }
        if (config != null) {
            return config;
        }
        // ⚠️ 该路径经 HTTP 不可达：CreateDataSource 会先把空配置交给连接器校验，
        // 而各连接器的 Validate 都拒绝 null 配置（错误文案正是 "invalid configuration"）。
        // 折叠成普通失败分支，避免在虚拟线程里抛 NPE。
        log.error("[datasource] failed to parse config: config is empty");
        syncLog.setStatus(DataSourceConstants.SYNC_LOG_STATUS_FAILED);
        syncLog.setFinishedAt(OffsetDateTime.now(ZoneOffset.UTC));
        syncLog.setErrorMessage("Invalid configuration: invalid configuration");
        auditWriter.bestEffortUpdateLog(syncLog);
        if (!wasPaused) {
            ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_ERROR);
        }
        ds.setErrorMessage(syncLog.getErrorMessage());
        auditWriter.bestEffortUpdate(ds);
        return null;
    }

    /** KB 的多模态开关：缺失时等价于 false。 */
    private static boolean isMultimodalEnabled(KnowledgeBaseRowView kb) {
        try {
            Method m = kb.getClass().getMethod("isMultimodalEnabled");
            Object v = m.invoke(kb);
            return v instanceof Boolean b && b;
        } catch (ReflectiveOperationException e) {
            // KB 没有 VLM 配置入口 → 等价于"没开多模态"（连接器因此不抽图片）
            return false;
        }
    }

    /** 外部 ID → bigint；空/非法返回 null。 */
    private static Long optionalId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            return IdCodec.optional(id, "id");
        } catch (RuntimeException e) {
            return null;
        }
    }
}
