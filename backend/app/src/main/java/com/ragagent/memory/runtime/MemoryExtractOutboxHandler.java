package com.ragagent.memory.runtime;

import com.ragagent.framework.task.OutboxTaskHandler;
import com.ragagent.framework.tracing.langfuse.LangfuseTaskScope;
import com.ragagent.memory.domain.extraction.MemoryExtractHandler;
import com.ragagent.memory.domain.extraction.MemoryExtractPayload;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** outbox {@code memory:extract} 的 worker：解析载荷、续接追踪、调用蒸馏端口。 */
@Component
public class MemoryExtractOutboxHandler implements OutboxTaskHandler {

    private static final Logger log = LoggerFactory.getLogger(MemoryExtractOutboxHandler.class);

    private final ObjectProvider<MemoryExtractHandler> handlerProvider;

    public MemoryExtractOutboxHandler(ObjectProvider<MemoryExtractHandler> handlerProvider) {
        this.handlerProvider = handlerProvider;
    }

    @Override
    public String type() {
        return JobOutboxMemoryExtractQueue.JOB_TYPE;
    }

    @Override
    public void handle(long outboxId, long tenantId, String payloadJson, boolean terminal) {
        MemoryExtractHandler handler = handlerProvider.getIfAvailable();
        if (handler == null) {
            log.warn("memory: no extraction handler bean, dropping task");
            return;
        }
        MemoryExtractPayload payload = MemoryExtractPayload.fromJson(payloadJson);
        try (LangfuseTaskScope scope = LangfuseTaskScope.start(
                "memory:extract",
                payload.tracing(),
                Map.of("subjectId", payload.subjectId(), "messageId", payload.messageId()),
                LangfuseTaskScope.previewPayload(payloadJson))) {
            handler.handle(payload);
        }
    }
}
