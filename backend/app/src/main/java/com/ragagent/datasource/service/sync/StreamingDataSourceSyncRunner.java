package com.ragagent.datasource.service.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.DataSourceConfig;
import com.ragagent.datasource.domain.DataSourceConstants;
import com.ragagent.datasource.domain.FetchedItem;
import com.ragagent.datasource.domain.connector.ConnectorException;
import com.ragagent.datasource.domain.connector.StreamHandler;
import com.ragagent.datasource.domain.connector.StreamingConnector;
import com.ragagent.datasource.domain.support.DataSourceException;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.domain.sync.SyncCursor;
import com.ragagent.datasource.domain.sync.SyncLog;
import com.ragagent.datasource.domain.sync.SyncResult;
import com.ragagent.datasource.repository.DataSourceRepository;
import com.ragagent.datasource.repository.SyncLogRepository;
import com.ragagent.framework.tenant.TenantConfigLookup;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 流式同步路径：边抓边灌、按页落检查点。
 *
 * <p>租户与自动标签必须在<b>开始抓取之前</b>备好，因为流是"到一条灌一条"。
 * 中途抓取失败时进度已经落在 {@code ds.lastSyncCursor} 上，队列的重试会从那里续跑
 * ——所以这里<b>不能</b>把 cursor 清掉。</p>
 */
@Component
public final class StreamingDataSourceSyncRunner {

    private static final Logger log = LoggerFactory.getLogger(StreamingDataSourceSyncRunner.class);

    private final TenantConfigLookup tenantService;
    private final DataSourceItemWriter itemWriter;
    private final DataSourceRepository dsRepo;
    private final SyncLogRepository syncLogRepo;
    private final DataSourceSyncResultService resultService;
    private final DataSourceSyncAuditWriter auditWriter;
    private final AutoTagProvider autoTagProvider;

    public StreamingDataSourceSyncRunner(TenantConfigLookup tenantService,
            DataSourceItemWriter itemWriter, DataSourceRepository dsRepo,
            SyncLogRepository syncLogRepo, DataSourceSyncResultService resultService,
            DataSourceSyncAuditWriter auditWriter, AutoTagProvider autoTagProvider) {
        this.tenantService = tenantService;
        this.itemWriter = itemWriter;
        this.dsRepo = dsRepo;
        this.syncLogRepo = syncLogRepo;
        this.resultService = resultService;
        this.auditWriter = auditWriter;
        this.autoTagProvider = autoTagProvider;
    }

    public void run(StreamingConnector sc, DataSource ds, SyncLog syncLog,
            DataSourceConfig config, DataSourceSyncPayload payload, boolean wasPaused,
            DataSourceSyncAuditWriter.ActivityTask activityTask) {
        if (!tenantService.exists(ds.getTenantId())) {
            log.error("[datasource] failed to get tenant info");
            resultService.updateSyncRunResult(ds, syncLog, new SyncResult(), null,
                    DataSourceConstants.SYNC_LOG_STATUS_FAILED,
                    "Failed to get tenant info: tenant not found", wasPaused, activityTask);
            throw new DataSourceException("tenant not found");
        }

        List<String> autoTagIds = SyncAutoTags.resolve(autoTagProvider, ds);

        boolean forceFull = payload.forceFull()
                || DataSourceConstants.SYNC_MODE_FULL.equals(ds.getSyncMode());
        // ⚠️ 实现边界：进程内队列拿不到重试计数 → attempt 恒 0
        // （等价于"用户手动全量同步的第一次尝试"：丢掉 cursor、重抓全部）。
        int attempt = 0;
        SyncCursor startCursor;
        try {
            startCursor = SyncCursorSupport.streamStartCursor(ds, forceFull, attempt);
        } catch (RuntimeException e) {
            log.error("[datasource] failed to parse sync cursor", e);
            resultService.updateSyncRunResult(ds, syncLog, new SyncResult(), null,
                    DataSourceConstants.SYNC_LOG_STATUS_FAILED,
                    "Invalid cursor: " + e.getMessage(), wasPaused, activityTask);
            throw e;
        }

        SyncResult result = new SyncResult();
        StreamSyncHandler handler = new StreamSyncHandler(itemWriter, dsRepo,
                syncLogRepo, ds, autoTagIds, result, syncLog);

        SyncCursor nextCursor = null;
        RuntimeException fetchErr = null;
        try {
            nextCursor = sc.fetchStream(config, startCursor, handler);
        } catch (RuntimeException e) {
            fetchErr = e;
        }

        if (fetchErr != null) {
            log.error("[datasource] streaming fetch failed", fetchErr);
            resultService.updateSyncRunResult(ds, syncLog, result, result.toJSON(),
                    DataSourceConstants.SYNC_LOG_STATUS_FAILED,
                    "Fetch failed: " + fetchErr.getMessage(), wasPaused, activityTask);
            throw fetchErr;
        }

        JsonNode resultJson = result.toJSON();
        String allFailed = DataSourceSyncResultService.allFetchedItemsFailedError(result);
        if (allFailed != null) {
            log.error("[datasource] streaming sync failed while processing fetched items: {}", allFailed);
            resultService.updateSyncRunResult(ds, syncLog, result, resultJson,
                    DataSourceConstants.SYNC_LOG_STATUS_FAILED, allFailed, wasPaused, activityTask);
            throw new DataSourceException(allFailed);
        }

        if (nextCursor != null) {
            ds.setLastSyncCursor(nextCursor.toJSON());
        }
        ds.setLastSyncAt(OffsetDateTime.now(ZoneOffset.UTC));

        String status = DataSourceConstants.SYNC_LOG_STATUS_SUCCESS;
        String errMsg = "";
        if (result.getFailed() > 0) {
            status = DataSourceConstants.SYNC_LOG_STATUS_PARTIAL;
            errMsg = result.getFailed() + " document(s) failed to sync";
            if (result.getDeletionFailed() > 0) {
                errMsg += "; " + result.getDeletionFailed()
                        + " deletion failure(s) will only retry on the next full sync";
            }
        }
        resultService.updateSyncRunResult(ds, syncLog, result, resultJson, status, errMsg,
                wasPaused, activityTask);
        log.info("[datasource] streaming sync completed: ds={} created={} updated={} deleted={} "
                        + "skipped={} failed={}", payload.dataSourceId(), result.getCreated(),
                result.getUpdated(), result.getDeleted(), result.getSkipped(), result.getFailed());
    }

    /**
     * 把流式抓取接到知识库灌入上。
     *
     * <p>{@code emit} 一条就灌一条（内存被限制在单条），{@code checkpoint} 在页边界
     * 把 cursor 与"到目前为止的计数"落库——UI 因此能看到一个长同步的中途进度，
     * 而不是从 0 直接跳到完成。</p>
     */
    private static final class StreamSyncHandler implements StreamHandler {

        private final DataSourceItemWriter itemWriter;
        private final DataSourceRepository dsRepo;
        private final SyncLogRepository syncLogRepo;
        private final DataSource ds;
        private final List<String> tagIds;
        private final SyncResult result;
        private final SyncLog syncLog;

        StreamSyncHandler(DataSourceItemWriter itemWriter, DataSourceRepository dsRepo,
                          SyncLogRepository syncLogRepo, DataSource ds, List<String> tagIds,
                          SyncResult result, SyncLog syncLog) {
            this.itemWriter = itemWriter;
            this.dsRepo = dsRepo;
            this.syncLogRepo = syncLogRepo;
            this.ds = ds;
            this.tagIds = tagIds;
            this.result = result;
            this.syncLog = syncLog;
        }

        /** 被中断即中止整条流；单条灌入失败<b>不</b>中止。 */
        @Override
        public void emit(FetchedItem item) {
            if (Thread.currentThread().isInterrupted()) {
                throw new ConnectorException("sync canceled");
            }
            result.setTotal(result.getTotal() + 1);
            itemWriter.applyFetchedItem(ds, item, tagIds, result, true);
        }

        /** cursor 落库 + 进度镜像进 sync_log（尽力而为）。 */
        @Override
        public void checkpoint(SyncCursor cursor) {
            if (cursor == null) {
                return;
            }
            ds.setLastSyncCursor(cursor.toJSON());
            dsRepo.updateSyncState(ds);

            syncLog.setItemsTotal(result.getTotal());
            syncLog.setItemsCreated(result.getCreated());
            syncLog.setItemsUpdated(result.getUpdated());
            syncLog.setItemsDeleted(result.getDeleted());
            syncLog.setItemsSkipped(result.getSkipped());
            syncLog.setItemsFailed(result.getFailed());
            try {
                syncLogRepo.updateResult(syncLog);
            } catch (RuntimeException e) {
                log.warn("[datasource] failed to persist sync log progress at checkpoint", e);
            }
        }
    }
}
