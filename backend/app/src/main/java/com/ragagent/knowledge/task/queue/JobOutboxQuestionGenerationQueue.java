package com.ragagent.knowledge.task.queue;

import com.ragagent.framework.task.JobOutboxWriter;
import com.ragagent.knowledge.domain.QuestionBatchPayload;
import org.springframework.stereotype.Component;

/** 问题生成队列的 outbox 实现。 */
@Component
public class JobOutboxQuestionGenerationQueue implements QuestionGenerationTaskQueue {

    static final String JOB_TYPE = "knowledge:question-gen";

    private final JobOutboxWriter outbox;

    public JobOutboxQuestionGenerationQueue(JobOutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Override
    public void enqueue(QuestionBatchPayload payload) {
        outbox.append(payload.tenantId(), JOB_TYPE, payload.toJson(), null);
    }
}
