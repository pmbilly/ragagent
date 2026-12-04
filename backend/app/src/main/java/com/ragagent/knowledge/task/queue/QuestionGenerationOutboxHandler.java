package com.ragagent.knowledge.task.queue;

import com.ragagent.framework.task.OutboxTaskHandler;
import com.ragagent.knowledge.domain.QuestionGenerationConsumer;
import org.springframework.stereotype.Component;

/** outbox {@code knowledge:question-gen} 的 worker。 */
@Component
public class QuestionGenerationOutboxHandler implements OutboxTaskHandler {

    private final QuestionGenerationConsumer consumer;

    public QuestionGenerationOutboxHandler(QuestionGenerationConsumer consumer) {
        this.consumer = consumer;
    }

    @Override
    public String type() {
        return JobOutboxQuestionGenerationQueue.JOB_TYPE;
    }

    @Override
    public void handle(long outboxId, long tenantId, String payload, boolean terminal) {
        consumer.handleJson(payload, terminal);
    }
}
