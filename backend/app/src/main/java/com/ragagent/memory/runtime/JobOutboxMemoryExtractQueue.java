package com.ragagent.memory.runtime;

import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.memory.domain.extraction.MemoryExtractPayload;
import com.ragagent.memory.domain.extraction.MemoryExtractTaskQueue;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Memory 蒸馏队列的 outbox 实现：与业务写同事务落 {@code job_outbox}，relay 提交后投 JobRunr。
 *
 * <p>延迟落在 {@code not_before}；重试由 JobRunr handler 与主体侧租约共同兜底。</p>
 */
@Component
public class JobOutboxMemoryExtractQueue implements MemoryExtractTaskQueue {

    static final String JOB_TYPE = "memory:extract";

    private final JobOutboxWriter outbox;

    public JobOutboxMemoryExtractQueue(JobOutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Override
    public void enqueue(MemoryExtractPayload payload, Duration delay) {
        outbox.append(payload.tenantId(), JOB_TYPE, payload.toJson(), null, delay);
    }
}
