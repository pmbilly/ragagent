package com.ragagent.datasource.task;

import com.ragagent.datasource.domain.sync.DataSourceSyncHandler;
import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.domain.sync.DataSourceSyncTaskQueue;
import com.ragagent.framework.task.OutboxTaskHandler;
import com.ragagent.framework.tracing.langfuse.LangfuseTaskScope;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** outbox {@code datasource:sync} worker：超时中断执行线程、失败交给 JobRunr 重试。 */
@Component
public class DataSourceSyncOutboxHandler implements OutboxTaskHandler {

    private static final Logger log = LoggerFactory.getLogger(DataSourceSyncOutboxHandler.class);

    private static final ScheduledExecutorService WATCHDOG =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "datasource-outbox-watchdog");
                thread.setDaemon(true);
                return thread;
            });

    private final ObjectProvider<DataSourceSyncHandler> handlerProvider;

    public DataSourceSyncOutboxHandler(ObjectProvider<DataSourceSyncHandler> handlerProvider) {
        this.handlerProvider = handlerProvider;
    }

    @Override
    public String type() {
        return DataSourceSyncTaskQueue.TASK_TYPE_DATA_SOURCE_SYNC;
    }

    @Override
    public void handle(long outboxId, long tenantId, String payloadJson, boolean terminal) {
        DataSourceQueuedTask queued = DataSourceQueuedTask.fromJson(payloadJson);
        DataSourceSyncPayload payload;
        try {
            payload = DataSourceSyncPayload.fromJson(queued.payload());
        } catch (RuntimeException e) {
            // 载荷坏掉是确定性失败：重试无意义，丢弃（与旧队列一致）
            log.error("[DataSourceSync] undecodable payload", e);
            return;
        }
        DataSourceSyncHandler handler = handlerProvider.getIfAvailable();
        if (handler == null) {
            log.error("[DataSourceSync] no DataSourceSyncHandler bean registered; dropping task");
            return;
        }
        long timeoutMillis = queued.timeoutMillis();
        Thread worker = Thread.currentThread();
        ScheduledFuture<?> watchdog = null;
        if (timeoutMillis > 0) {
            watchdog = WATCHDOG.schedule(() -> {
                log.warn("[DataSourceSync] task exceeded timeout {}ms, interrupting", timeoutMillis);
                worker.interrupt();
            }, timeoutMillis, TimeUnit.MILLISECONDS);
        }
        try (LangfuseTaskScope scope = LangfuseTaskScope.start(
                DataSourceSyncTaskQueue.TASK_TYPE_DATA_SOURCE_SYNC,
                payload.tracing(),
                Map.of("dataSourceId", payload.dataSourceId(), "syncLogId", payload.syncLogId()),
                LangfuseTaskScope.previewPayload(payloadJson))) {
            handler.handle(payload);
        } finally {
            if (watchdog != null) {
                watchdog.cancel(false);
            }
            Thread.interrupted();
        }
    }
}
