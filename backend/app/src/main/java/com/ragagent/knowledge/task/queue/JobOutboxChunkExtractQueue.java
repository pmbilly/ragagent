package com.ragagent.knowledge.task.queue;

import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.knowledge.domain.ExtractChunkPayload;
import org.springframework.stereotype.Component;

/** 分块抽取队列的 outbox 实现：与 finalizing 业务写同事务落 outbox。 */
@Component
public class JobOutboxChunkExtractQueue implements ChunkExtractTaskQueue {

    static final String JOB_TYPE = "knowledge:chunk-extract";

    private final JobOutboxWriter outbox;

    public JobOutboxChunkExtractQueue(JobOutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Override
    public void enqueue(ExtractChunkPayload payload) {
        outbox.append(payload.tenantId(), JOB_TYPE, payload.toJson(), null);
    }
}
