package com.ragagent.knowledge.wiki.repository.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.knowledge.wiki.domain.ingest.WikiIngestTask;
import java.time.Duration;

/** outbox 里的 wiki 任务载荷（原始 JSON 事件仓库与 rubric 保留）。 */
record WikiQueuedTask(String type, String payload, long processInMillis, int maxRetry,
                      long timeoutMillis, String taskId) {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    static WikiQueuedTask of(WikiIngestTask task) {
        return new WikiQueuedTask(task.type(), task.payload(),
                Math.max(task.processIn().toMillis(), 0L), task.maxRetry(),
                Math.max(task.timeout().toMillis(), 0L), task.taskId());
    }

    WikiIngestTask toTask() {
        return new WikiIngestTask(type, payload, Duration.ofMillis(processInMillis), maxRetry,
                Duration.ofMillis(timeoutMillis), taskId);
    }

    String toJson() {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (Exception e) {
            throw new IllegalStateException("failed to serialize wiki task", e);
        }
    }

    static WikiQueuedTask fromJson(String json) {
        try {
            return MAPPER.readValue(json, WikiQueuedTask.class);
        } catch (Exception e) {
            throw new IllegalStateException("failed to parse wiki task", e);
        }
    }
}
