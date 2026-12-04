package com.ragagent.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.jobrunr.jobs.lambdas.JobRequest;
import org.jobrunr.jobs.lambdas.JobRequestHandler;

/** JobRunr 的通用 outbox 任务请求：类型 + 载荷 + 租户，worker 侧分派。 */
public record OutboxJobRequest(long outboxId, long tenantId, String jobType, String payload,
                               int maxRetries)
        implements JobRequest {

    @Override
    @JsonIgnore
    public Class<? extends JobRequestHandler> getJobRequestHandler() {
        return OutboxJobRequestHandler.class;
    }
}
