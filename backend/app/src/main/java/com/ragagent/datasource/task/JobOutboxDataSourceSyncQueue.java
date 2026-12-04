package com.ragagent.datasource.task;

import com.ragagent.datasource.domain.sync.DataSourceSyncPayload;
import com.ragagent.datasource.domain.sync.DataSourceSyncTaskQueue;
import com.ragagent.framework.task.JobOutboxWriter;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** 数据源同步队列的 outbox 实现：TaskID 去重 → TASK_ID_CONFLICT；延迟/重试/超时保留。 */
@Component
public class JobOutboxDataSourceSyncQueue implements DataSourceSyncTaskQueue {

    private final JobOutboxWriter outbox;

    public JobOutboxDataSourceSyncQueue(JobOutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Override
    public Outcome enqueue(DataSourceSyncPayload payload, String taskId, int maxRetry,
                           Duration timeout) {
        long timeoutMillis = timeout == null || timeout.isNegative() ? 0L : timeout.toMillis();
        DataSourceQueuedTask queued = new DataSourceQueuedTask(payload.toJson(), timeoutMillis, taskId);
        try {
            boolean inserted = outbox.append(payload.tenantId(), TASK_TYPE_DATA_SOURCE_SYNC,
                    queued.toJson(), taskId, Duration.ZERO, maxRetry);
            return inserted ? Outcome.ENQUEUED : Outcome.TASK_ID_CONFLICT;
        } catch (RuntimeException e) {
            throw new DataSourceSyncEnqueueException("sync outbox enqueue failed: " + e.getMessage(), e);
        }
    }
}
