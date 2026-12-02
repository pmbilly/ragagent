package com.ragagent.datasource.service.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.DataSourceConstants;
import com.ragagent.datasource.domain.connector.Connector;
import com.ragagent.datasource.domain.connector.StreamingConnector;
import com.ragagent.datasource.domain.support.DataSourceException;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.domain.sync.SyncItemError;
import com.ragagent.datasource.domain.sync.SyncLog;
import com.ragagent.datasource.domain.sync.SyncResult;
import com.ragagent.datasource.service.sync.BatchDataSourceSyncRunner.FetchOutcome;
import com.ragagent.framework.tenant.TenantConfigLookup;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 同步执行器：{@code datasource:sync} 任务的入口——加载任务上下文、选择一次性/流式路径。
 *
 * <p>路径实现分别在 {@link BatchDataSourceSyncRunner} 与
 * {@link StreamingDataSourceSyncRunner}；结果落库共用 {@link DataSourceSyncResultService}。</p>
 */
@Component
public final class DataSourceSyncExecutor {

    private static final Logger log = LoggerFactory.getLogger(DataSourceSyncExecutor.class);

    private final DataSourceSyncContextLoader contextLoader;
    private final BatchDataSourceSyncRunner batchRunner;
    private final StreamingDataSourceSyncRunner streamingRunner;
    private final DataSourceSyncResultService resultService;
    private final DataSourceSyncAuditWriter auditWriter;
    private final TenantConfigLookup tenantService;

    public DataSourceSyncExecutor(DataSourceSyncContextLoader contextLoader,
            BatchDataSourceSyncRunner batchRunner, StreamingDataSourceSyncRunner streamingRunner,
            DataSourceSyncResultService resultService, DataSourceSyncAuditWriter auditWriter,
            TenantConfigLookup tenantService) {
        this.contextLoader = contextLoader;
        this.batchRunner = batchRunner;
        this.streamingRunner = streamingRunner;
        this.resultService = resultService;
        this.auditWriter = auditWriter;
        this.tenantService = tenantService;
    }

    /**
     * 队列里那个 {@code datasource:sync} 任务的真正实现。
     *
     * <h2>取消语义</h2>
     * <p>取消靠<b>线程中断</b>——队列在超时时 {@code Future.cancel(true)}，
     * 这里在循环与 {@code applyFetchedItem} 的边界上检查 {@link Thread#isInterrupted()}。</p>
     *
     * <h2>失败路径全部只记日志、不上抛</h2>
     * <p>除了"抓取失败"与"全部条目都失败"这两条显式上抛的路径，
     * 其余（数据源被删、同步日志缺失、知识库被删、租户查不到）都是<b>把日志标成
     * canceled/failed 后正常返回</b>——重试没有意义。</p>
     */
    public void handle(DataSourceSyncPayload payload) {
        // 发起人空串 = 系统任务；审计 details 带上 trigger。
        // ⚠️ 进程内队列拿不到任务 ID → task_id 缺席（已记入类注释）。
        DataSourceSyncAuditWriter.ActivityTask activityTask =
                new DataSourceSyncAuditWriter.ActivityTask("", payload.trigger());

        log.info("[datasource] processing data source sync: ds={} syncLog={}",
                payload.dataSourceId(), payload.syncLogId());

        DataSourceSyncContextLoader.SyncTaskContext ctx = contextLoader.load(payload);
        if (ctx == null) {
            return;
        }
        if (ctx.connector() instanceof StreamingConnector sc) {
            streamingRunner.run(sc, ctx.ds(), ctx.syncLog(), ctx.config(), payload,
                    ctx.wasPaused(), activityTask);
            return;
        }
        runBatch(payload, ctx, activityTask);
    }

    /**
     * 批量路径。
     *
     * <p>⚠️ 结构性差异：连接器的"结果与错误同时有效"无法用异常直接表达
     * （异常会中断返回），所以连接器把"仍然有效的结果"挂在异常上
     * （RSS 的接缝：PartialFetchException 实现 RssFetchState）。
     * 这里必须先 catch (PartialFetch)、从 state 里取回 items/cursor，
     * 再把 details 记成"部分同步"——顺序反了就会把一部分成功的运行记成整体失败。</p>
     */
    private void runBatch(DataSourceSyncPayload payload,
            DataSourceSyncContextLoader.SyncTaskContext ctx,
            DataSourceSyncAuditWriter.ActivityTask activityTask) {
        DataSource ds = ctx.ds();
        Connector connector = ctx.connector();
        boolean full = payload.forceFull()
                || DataSourceConstants.SYNC_MODE_FULL.equals(ds.getSyncMode());
        FetchOutcome fetched = batchRunner.fetch(connector, ctx.config(),
                SyncCursorSupport.safeParseCursor(ds), full);
        log.info("[datasource] {} sync fetched {} items", full ? "full" : "incremental",
                fetched.items() == null ? 0 : fetched.items().size());

        if (fetched.error() != null) {
            failFetch(ds, ctx.syncLog(), ctx.wasPaused(), fetched);
            throw fetched.error();
        }

        SyncResult result = new SyncResult();
        result.setTotal(fetched.items() == null ? 0 : fetched.items().size());

        if (!tenantService.exists(ds.getTenantId())) {
            failTenant(ds, ctx.syncLog(), ctx.wasPaused());
            throw new DataSourceException("tenant not found");
        }
        // tenant 作为参数传给知识库写入路径（KnowledgeBridge 显式收租户），不放 ThreadLocal。

        batchRunner.applyItems(ds, fetched.items(), result);
        finalizeBatch(payload, ds, ctx.syncLog(), ctx.wasPaused(), fetched, result, activityTask);
    }

    /** 抓取失败：cursor 仍落库，日志/数据源按原状态位更新后上抛。 */
    private void failFetch(DataSource ds, SyncLog syncLog, boolean wasPaused, FetchOutcome fetched) {
        batchRunner.persistCursorAfterFetchError(ds, fetched.nextCursor());
        log.error("[datasource] fetch operation failed", fetched.error());
        syncLog.setStatus(DataSourceConstants.SYNC_LOG_STATUS_FAILED);
        syncLog.setFinishedAt(OffsetDateTime.now(ZoneOffset.UTC));
        syncLog.setErrorMessage("Fetch failed: " + fetched.error().getMessage());
        auditWriter.bestEffortUpdateLog(syncLog);
        if (!wasPaused) {
            ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_ERROR);
        }
        ds.setErrorMessage(syncLog.getErrorMessage());
        auditWriter.bestEffortUpdate(ds);
    }

    /** 租户不存在：确定性失败，记录后由调用方上抛。 */
    private void failTenant(DataSource ds, SyncLog syncLog, boolean wasPaused) {
        log.error("[datasource] failed to get tenant info");
        syncLog.setStatus(DataSourceConstants.SYNC_LOG_STATUS_FAILED);
        syncLog.setFinishedAt(OffsetDateTime.now(ZoneOffset.UTC));
        syncLog.setErrorMessage("Failed to get tenant info: tenant not found");
        auditWriter.bestEffortUpdateLog(syncLog);
        if (!wasPaused) {
            ds.setStatus(DataSourceConstants.DATA_SOURCE_STATUS_ERROR);
        }
        ds.setErrorMessage(syncLog.getErrorMessage());
        auditWriter.bestEffortUpdate(ds);
    }

    /** 结果收口：全失败上抛；否则合并 warning/失败计数后落成功/部分成功。 */
    private void finalizeBatch(DataSourceSyncPayload payload, DataSource ds, SyncLog syncLog,
            boolean wasPaused, FetchOutcome fetched, SyncResult result,
            DataSourceSyncAuditWriter.ActivityTask activityTask) {
        JsonNode resultJson = result.toJSON();
        String allFailed = DataSourceSyncResultService.allFetchedItemsFailedError(result);
        if (allFailed != null) {
            log.error("[datasource] data source sync failed while processing fetched items: {}", allFailed);
            resultService.updateSyncRunResult(ds, syncLog, result, resultJson,
                    DataSourceConstants.SYNC_LOG_STATUS_FAILED, allFailed, wasPaused, activityTask);
            throw new DataSourceException(allFailed);
        }

        if (fetched.nextCursor() != null) {
            ds.setLastSyncCursor(fetched.nextCursor().toJSON());
        }
        ds.setLastSyncAt(OffsetDateTime.now(ZoneOffset.UTC));

        String syncStatus = DataSourceConstants.SYNC_LOG_STATUS_SUCCESS;
        String syncErrorMessage = "";
        List<String> fetchWarnings = fetched.warnings();
        if (!fetchWarnings.isEmpty()) {
            syncStatus = DataSourceConstants.SYNC_LOG_STATUS_PARTIAL;
            syncErrorMessage = "Some feeds failed: " + String.join("; ", fetchWarnings);
            List<SyncItemError> errors = result.getErrors() == null
                    ? new ArrayList<>() : new ArrayList<>(result.getErrors());
            for (String w : fetchWarnings) {
                SyncItemError e = new SyncItemError();
                e.setMessage(w);
                errors.add(e);
            }
            result.setErrors(errors);
            resultJson = result.toJSON();
        }
        if (result.getFailed() > 0) {
            syncStatus = DataSourceConstants.SYNC_LOG_STATUS_PARTIAL;
            if (!syncErrorMessage.isEmpty()) {
                syncErrorMessage += "; ";
            }
            syncErrorMessage += result.getFailed() + " document(s) failed to sync";
            if (result.getDeletionFailed() > 0) {
                syncErrorMessage += "; " + result.getDeletionFailed()
                        + " deletion failure(s) will only retry on the next full sync";
            }
        }
        resultService.updateSyncRunResult(ds, syncLog, result, resultJson, syncStatus,
                syncErrorMessage, wasPaused, activityTask);

        log.info("[datasource] data source sync completed: ds={} created={} updated={} deleted={}",
                payload.dataSourceId(), syncLog.getItemsCreated(), syncLog.getItemsUpdated(),
                syncLog.getItemsDeleted());
    }
}
