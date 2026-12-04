package com.ragagent.knowledge.wiki.repository.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestPayload;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestTask;
import org.springframework.stereotype.Component;

/** wiki 任务队列的 outbox 实现：TaskID 作为 pending/dispatched 去重键，延迟落 not_before。 */
@Component
public class JobOutboxWikiIngestQueue implements WikiIngestTaskQueue {

    static final String JOB_TYPE = "wiki:ingest";
    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private final JobOutboxWriter outbox;

    public JobOutboxWikiIngestQueue(JobOutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Override
    public boolean enqueue(WikiIngestTask task) {
        WikiIngestPayload payload;
        try {
            payload = MAPPER.readValue(task.payload(), WikiIngestPayload.class);
        } catch (Exception e) {
            throw new IllegalStateException("failed to parse wiki payload", e);
        }
        String dedupe = task.hasTaskId() ? task.taskId() : null;
        try {
            return outbox.append(payload.tenantId(), JOB_TYPE, WikiQueuedTask.of(task).toJson(),
                    dedupe, task.processIn(), task.maxRetry());
        } catch (RuntimeException e) {
            throw new IllegalStateException("wiki task enqueue failed: " + e.getMessage(), e);
        }
    }
}
