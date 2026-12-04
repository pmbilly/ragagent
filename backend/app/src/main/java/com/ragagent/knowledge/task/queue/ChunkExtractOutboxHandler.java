package com.ragagent.knowledge.task.queue;

import com.ragagent.framework.task.OutboxTaskHandler;
import com.ragagent.knowledge.domain.ChunkExtractConsumer;
import org.springframework.stereotype.Component;

/** outbox {@code knowledge:chunk-extract} 的 worker。 */
@Component
public class ChunkExtractOutboxHandler implements OutboxTaskHandler {

    private final ChunkExtractConsumer consumer;

    public ChunkExtractOutboxHandler(ChunkExtractConsumer consumer) {
        this.consumer = consumer;
    }

    @Override
    public String type() {
        return JobOutboxChunkExtractQueue.JOB_TYPE;
    }

    @Override
    public void handle(long outboxId, long tenantId, String payload, boolean terminal) {
        consumer.handleJson(payload, terminal);
    }
}
